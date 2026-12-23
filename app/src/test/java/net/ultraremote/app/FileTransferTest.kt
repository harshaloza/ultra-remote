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

/** Follows the host's rules in rustdesk libs/base/src/fs.rs and src/ui_cm_interface.rs. */
private class FakePc(override val windows: Boolean = true) : FileLink {
    val disk = ConcurrentHashMap<String, ByteArray>()
    val times = ConcurrentHashMap<String, Long>()
    val sent = LinkedBlockingQueue<Message>()
    private val toPhone = LinkedBlockingQueue<Any>()
    private val end = Any()
    var stallAfterConfirm = false
    var failWrites = false
    var cutShort = false
    @Volatile var echoes = 0
    @Volatile var isClosed = false

    private class Write(val path: String, val time: Long) { var part: ByteArrayOutputStream? = null }
    private val writes = HashMap<Int, Write>()
    val unfinishedWrites get() = synchronized(writes) { writes.size }

    fun reply(b: FileResponse.Builder.() -> Unit) { toPhone.put(Message.newBuilder().setFileResponse(FileResponse.newBuilder().apply(b)).build()) }
    fun ping() { toPhone.put(Message.newBuilder().setTestDelay(TestDelay.getDefaultInstance()).build()) }
    private fun err(id: Int, text: String) = reply { setError(FileTransferError.newBuilder().setId(id).setError(text)) }

    fun dir(path: String, vararg e: FileEntry.Builder) = reply { setDir(FileDirectory.newBuilder().setPath(path).apply { e.forEach { addEntries(it) } }) }

    override fun receive(): Message? = toPhone.take().let { if (it === end) null else it as Message }
    override fun close() { isClosed = true; toPhone.put(end) }

    override fun send(msg: Message) = synchronized(writes) {
        sent.put(msg)
        if (msg.hasTestDelay()) echoes++
        if (msg.hasFileAction()) action(msg.fileAction)
        if (msg.hasFileResponse()) response(msg.fileResponse)
    }

    private fun action(a: FileAction) {
        when (a.unionCase) {
            FileAction.UnionCase.READ_DIR -> if (a.readDir.path == "C:\\secret") err(0, "Access is denied. (os error 5)") else dir(a.readDir.path)
            FileAction.UnionCase.RECEIVE -> writes[a.receive.id] = Write(a.receive.path, a.receive.getFiles(0).modifiedTime)
            FileAction.UnionCase.CANCEL -> writes.remove(a.cancel.id)
            FileAction.UnionCase.SEND -> {
                val data = disk[a.send.path] ?: return err(a.send.id, "Not exists")
                reply { setDir(FileDirectory.newBuilder().setId(a.send.id).setPath(a.send.path).addEntries(FileEntry.newBuilder())) }
                reply { setDigest(FileTransferDigest.newBuilder().setId(a.send.id).setFileSize(data.size.toLong())) }
                reads[a.send.id] = data
            }
            FileAction.UnionCase.SEND_CONFIRM -> reads.remove(a.sendConfirm.id)?.let { data ->
                if (stallAfterConfirm) return
                val id = a.sendConfirm.id
                val pieces = data.toList().chunked(128 * 1024).map { it.toByteArray() } + ByteArray(0)
                for (p in if (cutShort) pieces.take(1) else pieces) {
                    val packed = Zstd.compress(p)
                    val use = p.isNotEmpty() && packed.size < p.size
                    reply { setBlock(FileTransferBlock.newBuilder().setId(id).setCompressed(use).setData(ByteString.copyFrom(if (use) packed else p))) }
                }
                reply { setDone(FileTransferDone.newBuilder().setId(id)) }
            }
            else -> {}
        }
    }
    private val reads = HashMap<Int, ByteArray>()

    private fun response(r: FileResponse) {
        when (r.unionCase) {
            FileResponse.UnionCase.DIGEST -> {
                val w = writes[r.digest.id] ?: return
                val old = disk[w.path]
                if (old == null) toPhone.put(Message.newBuilder().setFileAction(FileAction.newBuilder().setSendConfirm(
                    FileTransferSendConfirmRequest.newBuilder().setId(r.digest.id).setOffsetBlk(0))).build())
                else reply { setDigest(FileTransferDigest.newBuilder().setId(r.digest.id).setIsUpload(true)
                    .setIsIdentical(old.size.toLong() == r.digest.fileSize && times[w.path] == r.digest.lastModified)) }
            }
            FileResponse.UnionCase.BLOCK -> {
                if (failWrites) return err(r.block.id, "Access is denied. (os error 5)")
                val w = writes[r.block.id] ?: return
                (w.part ?: ByteArrayOutputStream().also { w.part = it }).write(r.block.data.toByteArray())
            }
            FileResponse.UnionCase.DONE -> writes.remove(r.done.id)?.let { w ->
                w.part?.let { disk[w.path] = it.toByteArray(); times[w.path] = w.time }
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
    override fun open() = bytes
    override fun keep() { kept = true }
    override fun discard() { discarded = true }
}

class FileTransferTest {
    private val pc = FakePc()
    private val files = RustDeskFiles { pc }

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

    @Test fun losing_the_connection_fails_the_transfer() {
        pc.disk["C:\\Users\\me\\big"] = ByteArray(10)
        pc.stallAfterConfirm = true
        atHome()
        val to = Saved()
        files.fetch(RemoteFile("big", false), to)
        until { it.transfers[0].total == 10L }
        pc.close()
        assertEquals(TransferState.FAILED, ended().state)
        assertTrue(to.discarded)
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
}
