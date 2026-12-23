package net.ultraremote.app

import com.github.luben.zstd.Zstd
import com.google.protobuf.ByteString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ultraremote.app.files.*
import net.ultraremote.app.proto.*
import net.ultraremote.app.protocol.rustdesk.FileLink
import net.ultraremote.app.protocol.rustdesk.RustDeskFiles
import net.ultraremote.app.protocol.rustdesk.RustDeskSession
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.random.Random

private class Half(val size: Long, val time: Long, var data: ByteArray)

/** Follows the host's rules in rustdesk libs/base/src/fs.rs and src/ui_cm_interface.rs. */
private class FakePc(before: FakePc? = null, override val windows: Boolean = true) : FileLink {
    val disk: ConcurrentHashMap<String, ByteArray> = before?.disk ?: ConcurrentHashMap()
    val times: ConcurrentHashMap<String, Long> = before?.times ?: ConcurrentHashMap()
    val folders: MutableSet<String> = before?.folders ?: ConcurrentHashMap.newKeySet()
    /** The ".download" and ".digest" files. */
    val halves: ConcurrentHashMap<String, Half> = before?.halves ?: ConcurrentHashMap()
    val sent = LinkedBlockingQueue<Message>()
    private val toPhone = LinkedBlockingQueue<Any>()
    private val end = Any()
    var stallAfterConfirm = false
    var failWrites = false
    var cutShort = false
    /** The connection breaks after this many blocks in either direction. */
    var blocksLeft = Int.MAX_VALUE
    var unreadable: String? = null
    @Volatile var echoes = 0
    @Volatile var isClosed = false

    private class Write(val path: String, val files: List<FileEntry>, var num: Int) {
        var open = false
        var digest = 0L to 0L
        fun path(i: Int) = if (files[i].name.isEmpty()) path else path + "\\" + files[i].name
    }
    private class Read(val path: String, val names: List<String>) { var num = 0 }
    private val writes = HashMap<Int, Write>()
    private val reads = HashMap<Int, Read>()
    val unfinishedWrites get() = synchronized(writes) { writes.size }

    fun reply(b: FileResponse.Builder.() -> Unit) { toPhone.put(Message.newBuilder().setFileResponse(FileResponse.newBuilder().apply(b)).build()) }
    private fun act(b: FileAction.Builder.() -> Unit) { toPhone.put(Message.newBuilder().setFileAction(FileAction.newBuilder().apply(b)).build()) }
    fun ping() { toPhone.put(Message.newBuilder().setTestDelay(TestDelay.getDefaultInstance()).build()) }
    private fun err(id: Int, text: String) = reply { setError(FileTransferError.newBuilder().setId(id).setError(text)) }

    fun dir(path: String, vararg e: FileEntry.Builder) = reply { setDir(FileDirectory.newBuilder().setPath(path).apply { e.forEach { addEntries(it) } }) }

    override fun receive(): Message? = toPhone.take().let { if (it === end) null else it as Message }
    override fun close() { isClosed = true; toPhone.put(end) }

    private fun breaks(): Boolean {
        if (blocksLeft-- > 0) return false
        close()
        return true
    }

    override fun send(msg: Message) = synchronized(writes) {
        if (isClosed) error("socket closed")
        sent.put(msg)
        if (msg.hasTestDelay()) echoes++
        if (msg.hasFileAction()) action(msg.fileAction)
        if (msg.hasFileResponse()) response(msg.fileResponse)
    }

    private fun action(a: FileAction) {
        when (a.unionCase) {
            FileAction.UnionCase.READ_DIR -> if (a.readDir.path == "C:\\secret") err(0, "Access is denied. (os error 5)") else dir(a.readDir.path)
            FileAction.UnionCase.CREATE -> { folders += a.create.path; reply { setDone(FileTransferDone.newBuilder().setId(a.create.id)) } }
            FileAction.UnionCase.RECEIVE -> writes[a.receive.id] = Write(a.receive.path, a.receive.filesList, a.receive.fileNum)
            FileAction.UnionCase.CANCEL -> writes.remove(a.cancel.id)?.let { if (it.open) halves.remove(it.path(it.num)) }
            FileAction.UnionCase.SEND -> {
                val path = a.send.path
                val names = if (disk.containsKey(path)) listOf("")
                    else disk.keys.filter { it.startsWith(path + "\\") }.map { it.removePrefix(path + "\\") }.sorted()
                if (names.isEmpty() && path !in folders) return err(a.send.id, "Not exists")
                val job = Read(path, names).also { reads[a.send.id] = it }
                reply { setDir(FileDirectory.newBuilder().setId(a.send.id).setPath(path).addAllEntries(names.map {
                    FileEntry.newBuilder().setName(it).setEntryType(FileType.File).setSize(disk[job.at(it)]!!.size.toLong()).build() })) }
                offer(a.send.id, job)
            }
            FileAction.UnionCase.SEND_CONFIRM -> {
                val c = a.sendConfirm
                val r = reads[c.id]
                if (r != null) { if (c.fileNum == r.num) read(c, r); return }
                val w = writes[c.id] ?: return
                if (w.num != c.fileNum) return // "file num truncated, ignoring"
                if (c.skip) { w.open = false; w.num++ }
                else if (c.offsetBlk > 0) {
                    val h = halves[w.path(w.num)] ?: return
                    h.data = h.data.copyOf(c.offsetBlk)
                    w.open = true
                }
            }
            else -> {}
        }
    }

    private fun Read.at(name: String) = if (name.isEmpty()) path else path + "\\" + name

    private fun offer(id: Int, r: Read) {
        while (r.num < r.names.size && r.names[r.num] == unreadable) {
            val n = r.num++
            reply { setError(FileTransferError.newBuilder().setId(id).setFileNum(n).setSkipped(true).setError("in use")) }
        }
        if (r.num == r.names.size) { reads.remove(id); return reply { setDone(FileTransferDone.newBuilder().setId(id)) } }
        val path = r.at(r.names[r.num])
        reply { setDigest(FileTransferDigest.newBuilder().setId(id).setFileNum(r.num).setFileSize(disk[path]!!.size.toLong()).setLastModified(times[path] ?: 0)) }
    }

    private fun read(c: FileTransferSendConfirmRequest, r: Read) {
        if (stallAfterConfirm) return
        if (c.skip) {
            r.num++
            if (r.names.size == 1) { reads.remove(c.id); return err(c.id, "skipped") }
            return offer(c.id, r)
        }
        val rest = disk[r.at(r.names[r.num])]!!.drop(c.offsetBlk).toByteArray()
        val pieces = rest.toList().chunked(128 * 1024).map { it.toByteArray() } + ByteArray(0)
        for (p in if (cutShort) pieces.take(1) else pieces) {
            if (breaks()) return
            val packed = Zstd.compress(p)
            val use = p.isNotEmpty() && packed.size < p.size
            reply { setBlock(FileTransferBlock.newBuilder().setId(c.id).setFileNum(r.num).setCompressed(use).setData(ByteString.copyFrom(if (use) packed else p))) }
        }
        if (cutShort) return reply { setDone(FileTransferDone.newBuilder().setId(c.id)) }
        r.num++
        offer(c.id, r)
    }

    private fun finish(w: Write) {
        if (!w.open) return
        val h = halves.remove(w.path(w.num)) ?: return
        disk[w.path(w.num)] = h.data
        times[w.path(w.num)] = w.files[w.num].modifiedTime
    }

    private fun response(r: FileResponse) {
        when (r.unionCase) {
            FileResponse.UnionCase.DIGEST -> {
                val d = r.digest
                val w = writes[d.id] ?: return
                val path = w.path(d.fileNum)
                val half = halves[path]
                val old = disk[path]
                w.digest = d.fileSize to d.lastModified
                val answer = FileTransferDigest.newBuilder().setId(d.id).setFileNum(d.fileNum).setIsUpload(true)
                if (d.isResume && half != null && half.size == d.fileSize && half.time == d.lastModified && half.data.isNotEmpty())
                    reply { setDigest(answer.setIsIdentical(true).setTransferredSize(half.data.size.toLong())) }
                else if (old == null) act { setSendConfirm(FileTransferSendConfirmRequest.newBuilder().setId(d.id).setFileNum(d.fileNum).setOffsetBlk(0)) }
                else reply { setDigest(answer.setIsIdentical(old.size.toLong() == d.fileSize && times[path] == d.lastModified)) }
            }
            FileResponse.UnionCase.BLOCK -> {
                if (breaks()) return
                val b = r.block
                if (failWrites) return err(b.id, "Access is denied. (os error 5)")
                val w = writes[b.id] ?: return
                if (b.fileNum != w.num || !w.open) {
                    finish(w)
                    w.num = b.fileNum
                    w.open = true
                    halves[w.path(w.num)] = Half(w.digest.first, w.digest.second, ByteArray(0))
                }
                halves[w.path(w.num)]!!.let { it.data += b.data.toByteArray() }
            }
            FileResponse.UnionCase.DONE -> writes.remove(r.done.id)?.let { w ->
                finish(w)
                reply { setDone(FileTransferDone.newBuilder().setId(r.done.id)) }
            }
            else -> {}
        }
    }
}

private class Saved : SaveTarget {
    val bytes = ByteArrayOutputStream()
    @Volatile var kept = false
    @Volatile var discarded = false
    override fun open(from: Long): ByteArrayOutputStream {
        val had = bytes.toByteArray().copyOf(from.toInt())
        bytes.reset()
        bytes.write(had)
        return bytes
    }
    override fun keep() { kept = true }
    override fun discard() { discarded = true }
}

class FileTransferTest {
    private val pc = FakePc()
    private val files = RustDeskFiles({ pc })

    @After fun end() = files.close()

    private fun until(what: (FilesState) -> Boolean) = runBlocking { withTimeout(5_000) { files.state.first(what) } }
    private fun ended() = until { it.transfers.isNotEmpty() && !it.busy }.transfers.first()
    private fun atHome(vararg e: FileEntry.Builder) {
        files.open()
        pc.dir("C:\\Users\\me", *e)
        until { it.path == "C:\\Users\\me" && !it.loading }
    }
    private fun phoneFile(name: String, data: ByteArray, time: Long = 1000) =
        PhoneFile(name, data.size.toLong(), time) { ByteArrayInputStream(data) }

    @Test fun folders_come_first_and_names_are_sorted() {
        atHome(
            FileEntry.newBuilder().setName("b.txt").setEntryType(FileType.File).setSize(5),
            FileEntry.newBuilder().setName("Zoo").setEntryType(FileType.Dir),
            FileEntry.newBuilder().setName("A.txt").setEntryType(FileType.File),
            FileEntry.newBuilder().setName("apps").setEntryType(FileType.DirLink),
        )
        assertEquals(listOf("apps", "Zoo", "A.txt", "b.txt"), files.state.value.files.map { it.name })
        assertEquals(listOf(true, true, false, false), files.state.value.files.map { it.isFolder })
    }

    @Test fun a_refused_folder_keeps_the_last_one() {
        atHome()
        files.list("C:\\secret")
        val s = until { it.error.isNotEmpty() }
        assertEquals("C:\\Users\\me", s.path)
        assertFalse(s.loading)
    }

    @Test fun sends_a_file_with_its_date() {
        val data = Random(1).nextBytes(700_000)
        atHome()
        files.send(phoneFile("photo.jpg", data, time = 1234))
        assertEquals(TransferState.DONE, ended().state)
        assertArrayEquals(data, pc.disk["C:\\Users\\me\\photo.jpg"])
        assertEquals(1234L, pc.times["C:\\Users\\me\\photo.jpg"])
    }

    @Test fun sends_an_empty_file() {
        atHome()
        files.send(phoneFile("empty.txt", ByteArray(0)))
        assertEquals(TransferState.DONE, ended().state)
        assertEquals(0, pc.disk["C:\\Users\\me\\empty.txt"]!!.size)
    }

    @Test fun asks_before_replacing() {
        val path = "C:\\Users\\me\\a.txt"
        pc.disk[path] = "old".toByteArray()
        atHome()
        files.send(phoneFile("a.txt", "new one".toByteArray()))
        val id = until { s -> s.transfers.any { it.state == TransferState.ASKING } }.transfers.first().id
        assertEquals("old", pc.disk[path]!!.decodeToString())
        files.answer(id, replace = true)
        assertEquals(TransferState.DONE, ended().state)
        assertEquals("new one", pc.disk[path]!!.decodeToString())
    }

    @Test fun keeps_the_pcs_file_when_told_to() {
        val path = "C:\\Users\\me\\a.txt"
        pc.disk[path] = "old".toByteArray()
        atHome()
        files.send(phoneFile("a.txt", "new one".toByteArray()))
        files.answer(until { s -> s.transfers.any { it.state == TransferState.ASKING } }.transfers.first().id, replace = false)
        assertEquals(TransferState.CANCELLED, ended().state)
        assertEquals("old", pc.disk[path]!!.decodeToString())
        assertEquals(0, pc.unfinishedWrites)
    }

    @Test fun does_not_send_the_same_file_twice() {
        atHome()
        files.send(phoneFile("a.txt", "same".toByteArray()))
        ended()
        files.send(phoneFile("a.txt", "same".toByteArray()))
        val t = until { it.transfers.size == 2 && !it.busy }.transfers.first()
        assertEquals("Already on the PC", t.note)
    }

    @Test fun a_refused_write_is_reported() {
        pc.failWrites = true
        atHome()
        files.send(phoneFile("a.txt", ByteArray(300_000)))
        val t = ended()
        assertEquals(TransferState.FAILED, t.state)
        assertTrue(t.note.contains("denied"))
    }

    @Test fun fetches_packed_and_plain_pieces() {
        val data = ByteArray(300_000) { 7 } + Random(2).nextBytes(200_000)
        pc.disk["C:\\Users\\me\\log.bin"] = data
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("log.bin", false, 5), to)
        assertEquals(TransferState.DONE, ended().state)
        assertArrayEquals(data, to.bytes.toByteArray())
        assertTrue(to.kept && !to.discarded)
    }

    @Test fun fetches_an_empty_file() {
        pc.disk["C:\\Users\\me\\e"] = ByteArray(0)
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("e", false), to)
        assertEquals(TransferState.DONE, ended().state)
        assertTrue(to.kept)
    }

    @Test fun an_incomplete_file_is_not_kept() {
        pc.disk["C:\\Users\\me\\big"] = Random(3).nextBytes(400_000)
        pc.cutShort = true
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("big", false), to)
        assertEquals(TransferState.FAILED, ended().state)
        assertTrue(to.discarded && !to.kept)
    }

    @Test fun cancelling_removes_the_piece_and_the_next_one_still_runs() {
        pc.disk["C:\\Users\\me\\big"] = ByteArray(10)
        pc.stallAfterConfirm = true
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("big", false), to)
        until { it.transfers[0].total == 10L }
        files.send(phoneFile("next.txt", "hi".toByteArray()))
        files.cancel(until { it.transfers.size == 2 }.transfers[1].id)
        val s = until { !it.busy }
        assertEquals(listOf(TransferState.DONE, TransferState.CANCELLED), s.transfers.map { it.state })
        assertTrue(to.discarded)
    }

    @Test fun losing_the_connection_keeps_the_piece() {
        pc.disk["C:\\Users\\me\\big"] = ByteArray(10)
        pc.stallAfterConfirm = true
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("big", false), to)
        until { it.transfers[0].total == 10L }
        pc.close()
        assertEquals(TransferState.STOPPED, ended().state)
        assertFalse(to.discarded || to.kept)
        assertFalse(until { !it.connected }.error.isEmpty())
    }

    @Test fun leaving_waits_for_running_transfers() {
        atHome()
        pc.disk["C:\\Users\\me\\a.txt"] = "old".toByteArray()
        files.send(phoneFile("a.txt", "new".toByteArray()))
        val id = until { s -> s.transfers.any { it.state == TransferState.ASKING } }.transfers.first().id
        files.leave()
        assertFalse(pc.isClosed)
        files.answer(id, true)
        assertEquals(TransferState.DONE, ended().state)
        assertEquals("", until { !it.connected }.error)
        assertTrue(pc.isClosed)
    }

    @Test fun answers_the_keep_alive() {
        atHome()
        pc.ping()
        files.list("D:\\")
        until { it.path == "D:\\" }
        assertEquals(1, pc.echoes)
    }

    @Test fun windows_paths() {
        val p = PcPaths(windows = true)
        assertEquals("C:\\", p.child("/", "C:"))
        assertEquals("C:\\Users", p.child("C:\\", "Users"))
        assertEquals("C:\\Users\\me", p.child("C:\\Users", "me"))
        assertEquals("C:\\Users", p.parent("C:\\Users\\me"))
        assertEquals("C:\\", p.parent("C:\\Users"))
        assertEquals("/", p.parent("C:\\"))
        assertNull(p.parent("/"))
        assertEquals("me", p.title("C:\\Users\\me"))
        assertEquals("C:", p.title("C:\\"))
    }

    @Test fun linux_paths() {
        val p = PcPaths(windows = false)
        assertEquals("/home", p.child("/", "home"))
        assertEquals("/", p.parent("/home"))
        assertEquals("/home", p.parent("/home/me"))
    }

    @Test fun names_are_made_safe() {
        assertEquals("a_b.txt", safeFileName("a/b.txt"))
        assertEquals(".._evil", safeFileName("..\\evil"))
        assertEquals("_con.txt", safeFileName("con.txt"))
        assertEquals("file", safeFileName(".."))
        assertEquals("name", safeFileName("name. "))
    }

    @Test fun the_file_login_belongs_to_the_session() {
        val l = RustDeskSession.buildFileLogin("123", byteArrayOf(1), "me", "Phone", 77)
        val main = RustDeskSession.buildLoginRequest("123", byteArrayOf(1), "me", "Phone", 77)
        assertTrue(l.hasFileTransfer())
        assertFalse(main.hasFileTransfer())
        assertEquals(listOf(main.sessionId, main.myId, main.myName), listOf(l.sessionId, l.myId, l.myName))
    }

    @Test fun tells_when_a_copy_starts_and_ends() {
        val a = Transfer(1, "a.mp4", toPc = false)
        val b = Transfer(2, "b.jpg", toPc = true)
        assertEquals("Saving a.mp4", transferNews(emptyList(), listOf(a)))
        assertEquals("Sending 2 files", transferNews(listOf(a), listOf(b.copy(id = 3), b, a)))
        val running = a.copy(state = TransferState.RUNNING)
        assertNull(transferNews(listOf(a), listOf(running)))
        assertNull(transferNews(listOf(running), listOf(running.copy(done = 5))))
        assertEquals("a.mp4 is saved on this phone", transferNews(listOf(running), listOf(a.copy(state = TransferState.DONE))))
        assertEquals("a.mp4 is saved on this phone", transferNews(emptyList(), listOf(a.copy(state = TransferState.DONE))))
        assertEquals("b.jpg is on the PC", transferNews(listOf(b), listOf(b.copy(state = TransferState.DONE))))
        assertEquals("The PC already has b.jpg", transferNews(listOf(b), listOf(b.copy(state = TransferState.ASKING))))
        assertNull(transferNews(listOf(b), listOf(b.copy(state = TransferState.CANCELLED))))
        assertNull(transferNews(listOf(a), emptyList()))
    }

    // --- Folders ---

    private fun tree(vararg f: Pair<String, ByteArray>, empty: List<String> = emptyList()) =
        PhoneFolder("Trip") { PhoneTree(f.map { (n, d) -> phoneFile(n, d) }, empty) }
    private val a = Random(11).nextBytes(300_000)
    private val b = Random(12).nextBytes(500_000)
    private val c = Random(13).nextBytes(200_000)
    private fun savedAll(m: Map<String, Saved>) = m.filterValues { it.kept }.mapValues { it.value.bytes.toByteArray().toList() }

    @Test fun sends_a_folder_with_empty_ones() {
        atHome()
        files.send(tree("a.bin" to a, "sub/none.txt" to ByteArray(0), "sub/deep/b.bin" to b, empty = listOf("later/on")))
        val t = ended()
        assertEquals(TransferState.DONE, t.state)
        assertEquals(3, t.files)
        val home = "C:\\Users\\me\\Trip"
        assertArrayEquals(a, pc.disk["$home\\a.bin"])
        assertArrayEquals(b, pc.disk["$home\\sub\\deep\\b.bin"])
        assertEquals(0, pc.disk["$home\\sub\\none.txt"]!!.size)
        assertEquals(setOf("$home\\later\\on"), pc.folders)
        assertTrue(pc.halves.isEmpty())
    }

    @Test fun sends_an_empty_folder() {
        atHome()
        files.send(tree())
        assertEquals(TransferState.DONE, ended().state)
        assertEquals(setOf("C:\\Users\\me\\Trip"), pc.folders)
    }

    @Test fun asks_once_for_a_folder() {
        for (replace in listOf(true, false)) {
            val pc = FakePc()
            val files = RustDeskFiles({ pc })
            val home = "C:\\Users\\me\\Trip"
            pc.disk["$home\\a.bin"] = byteArrayOf(1)
            pc.disk["$home\\c.bin"] = byteArrayOf(3)
            files.open()
            pc.dir("C:\\Users\\me")
            runBlocking { withTimeout(5_000) { files.state.first { it.path.isNotEmpty() } } }
            files.send(tree("a.bin" to a, "b.bin" to b, "c.bin" to c))
            runBlocking { withTimeout(5_000) { files.state.first { s -> s.transfers.any { it.state == TransferState.ASKING } } } }
            files.answer(files.state.value.transfers[0].id, replace)
            val t = runBlocking { withTimeout(5_000) { files.state.first { !it.busy } } }.transfers[0]
            assertEquals(TransferState.DONE, t.state)
            assertEquals(!replace, t.note.contains("2 files"))
            assertArrayEquals(if (replace) a else byteArrayOf(1), pc.disk["$home\\a.bin"])
            assertArrayEquals(b, pc.disk["$home\\b.bin"])
            assertArrayEquals(if (replace) c else byteArrayOf(3), pc.disk["$home\\c.bin"])
            files.close()
        }
    }

    @Test fun fetches_a_folder_without_leaving_it() {
        val home = "C:\\Users\\me\\Trip"
        pc.disk["$home\\a.bin"] = a
        pc.disk["$home\\sub\\none"] = ByteArray(0)
        pc.disk["$home\\..\\..\\evil.txt"] = c
        pc.disk["$home\\locked"] = b
        pc.unreadable = "locked"
        atHome()
        val got = ConcurrentHashMap<String, Saved>()
        files.fetch(RemoteFile("Trip", true), SaveFolder { p -> Saved().also { got[p] = it } })
        val t = ended()
        assertEquals(TransferState.DONE, t.state)
        assertEquals("Saved, but 1 file couldn't be read", t.note)
        assertEquals(mapOf("a.bin" to a.toList(), "sub/none" to emptyList(), "file/file/evil.txt" to c.toList()), savedAll(got))
    }

    // --- Going on after an interruption ---

    /** Breaks the connection after [breakAt] blocks, connects again and goes on, until it is through. */
    private fun interrupted(breakAt: Int, sameSession: Boolean, start: (RustDeskFiles) -> Unit, before: FakePc): Pair<FakePc, Transfer> {
        val shelf = RustDeskFiles.Shelf()
        var pc = before
        pc.blocksLeft = breakAt
        var files = RustDeskFiles({ pc }, { shelf })
        fun wait(what: (FilesState) -> Boolean) = runBlocking { withTimeout(5_000) { files.state.first(what) } }
        try {
            files.open()
            pc.dir("C:\\Users\\me")
            wait { it.path.isNotEmpty() }
            start(files)
            var t = wait { s -> s.transfers.isNotEmpty() && !s.busy }.transfers[0]
            repeat(40) {
                if (t.state != TransferState.STOPPED) return pc to t
                wait { !it.connected }
                pc = FakePc(pc).also { it.blocksLeft = breakAt }
                if (!sameSession) {
                    files.close()
                    files = RustDeskFiles({ pc }, { shelf })
                }
                files.open()
                wait { it.connected && it.transfers.isNotEmpty() }
                files.resume(t.id)
                t = wait { s -> !s.busy && s.transfers[0].state != TransferState.WAITING }.transfers[0]
            }
            error("never finished: $t")
        } finally {
            files.close()
        }
    }

    @Test fun an_interrupted_folder_arrives_whole_wherever_it_breaks() {
        for (breakAt in 3..12) for (same in listOf(true, false)) {
            val (pc, t) = interrupted(breakAt, same, { it.send(tree("a.bin" to a, "sub/b.bin" to b, "none" to ByteArray(0), "c.bin" to c)) }, FakePc())
            assertEquals("break $breakAt", TransferState.DONE, t.state)
            val home = "C:\\Users\\me\\Trip"
            assertEquals(mapOf("a.bin" to a.toList(), "sub\\b.bin" to b.toList(), "none" to emptyList(), "c.bin" to c.toList()),
                pc.disk.mapKeys { it.key.removePrefix("$home\\") }.mapValues { it.value.toList() })
            assertTrue(pc.halves.isEmpty())
        }
    }

    @Test fun an_interrupted_folder_is_fetched_whole_wherever_it_breaks() {
        for (breakAt in 2..12) for (same in listOf(true, false)) {
            val first = FakePc()
            val home = "C:\\Users\\me\\Trip"
            first.disk["$home\\a.bin"] = a
            first.disk["$home\\sub\\b.bin"] = b
            first.disk["$home\\none"] = ByteArray(0)
            val got = ConcurrentHashMap<String, Saved>()
            var made = 0
            val (_, t) = interrupted(breakAt, same, { it.fetch(RemoteFile("Trip", true), SaveFolder { p -> made++; Saved().also { s -> got[p] = s } }) }, first)
            assertEquals("break $breakAt", TransferState.DONE, t.state)
            assertEquals(mapOf("a.bin" to a.toList(), "sub/b.bin" to b.toList(), "none" to emptyList()), savedAll(got))
            assertEquals(3, made) // went on with the same files
        }
    }

    @Test fun single_files_go_on_too() {
        val (pc, up) = interrupted(2, false, { it.send(phoneFile("b.bin", b)) }, FakePc())
        assertEquals(TransferState.DONE, up.state)
        assertArrayEquals(b, pc.disk["C:\\Users\\me\\b.bin"])
        val to = Saved()
        val (last, down) = interrupted(2, false, { it.fetch(RemoteFile("b.bin", false), to) }, FakePc(pc))
        assertEquals(TransferState.DONE, down.state)
        assertArrayEquals(b, to.bytes.toByteArray())
        // The last try didn't ask for the whole file again.
        assertTrue(last.sent.any { it.hasFileAction() && it.fileAction.sendConfirm.offsetBlk > 0 })
    }

    @Test fun a_file_that_changed_meanwhile_starts_again() {
        val path = "C:\\Users\\me\\b.bin"
        pc.disk[path] = b
        pc.blocksLeft = 2
        val pcs = mutableListOf(pc)
        val files = RustDeskFiles({ pcs.last() })
        fun wait(what: (FilesState) -> Boolean) = runBlocking { withTimeout(5_000) { files.state.first(what) } }
        files.open()
        pc.dir("C:\\Users\\me")
        wait { it.path.isNotEmpty() }
        val saved = mutableListOf<Saved>()
        files.fetch(RemoteFile("Trip", true).copy(name = "b.bin"), SaveFolder { Saved().also { s -> saved += s } })
        wait { s -> s.transfers.any { it.state == TransferState.STOPPED } && !s.connected }
        pcs += FakePc(pc)
        pc.disk[path] = a
        files.open()
        wait { it.connected }
        files.resume(files.state.value.transfers[0].id)
        wait { it.transfers[0].state == TransferState.DONE }
        assertTrue(saved[0].discarded)
        assertArrayEquals(a, saved[1].bytes.toByteArray())
        files.close()
    }

    @Test fun giving_up_an_interrupted_copy_removes_the_piece() {
        pc.disk["C:\\Users\\me\\b.bin"] = b
        pc.blocksLeft = 2
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("b.bin", false), to)
        until { s -> s.transfers.any { it.state == TransferState.STOPPED } }
        files.clearFinished()
        assertEquals(1, files.state.value.transfers.size)
        assertFalse(to.discarded)
        files.cancel(files.state.value.transfers[0].id)
        val limit = System.currentTimeMillis() + 5_000
        while (!to.discarded && System.currentTimeMillis() < limit) Thread.sleep(20)
        assertTrue(to.discarded)
        assertEquals(TransferState.CANCELLED, files.state.value.transfers[0].state)
    }
}
