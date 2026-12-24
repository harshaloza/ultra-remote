package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.ByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.ultraremote.app.files.FilesState
import net.ultraremote.app.files.PcPaths
import net.ultraremote.app.files.PhoneFile
import net.ultraremote.app.files.PhoneFolder
import net.ultraremote.app.files.PhoneTree
import net.ultraremote.app.files.RemoteFile
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.SaveFolder
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.files.Transfer
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.files.safeFileName
import net.ultraremote.app.proto.FileAction
import net.ultraremote.app.proto.FileDirCreate
import net.ultraremote.app.proto.FileDirectory
import net.ultraremote.app.proto.FileEntry
import net.ultraremote.app.proto.FileResponse
import net.ultraremote.app.proto.FileTransferBlock
import net.ultraremote.app.proto.FileTransferCancel
import net.ultraremote.app.proto.FileTransferDigest
import net.ultraremote.app.proto.FileTransferDone
import net.ultraremote.app.proto.FileTransferReceiveRequest
import net.ultraremote.app.proto.FileTransferSendConfirmRequest
import net.ultraremote.app.proto.FileTransferSendRequest
import net.ultraremote.app.proto.FileType
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.ReadDir
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * RustDesk's file messages, one copy at a time. A folder is a list of files in one copy.
 *
 * To the PC:   receive + digest →, ← confirm (or ← digest when the file exists), blocks + done →, ← done
 * To the phone: send →, ← digest, confirm →, ← blocks + done
 * Either way a file ends with an empty block, which is also what creates an empty file.
 *
 * Either side can go on with a part of a file: the confirm then says from which byte.
 *
 * @param openShelf gives this PC's interrupted copies; asked when the first connection is open.
 * @param connect opens the connection for files; blocks, and throws with a reason when it can't.
 */
class RustDeskFiles(
    private val connect: () -> FileLink,
    private val openShelf: () -> Shelf = ::Shelf,
) : RemoteFiles {

    private val _state = MutableStateFlow(FilesState())
    override val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    // Guarded by lock; link and closed are also read without it.
    @Volatile private var link: FileLink? = null
    private var connecting = false
    private var wanted = false
    @Volatile private var closed = false

    override fun open() {
        synchronized(lock) {
            wanted = true
            if (closed || link != null || connecting) return
            connecting = true
        }
        _state.update { it.copy(loading = true, error = "") }
        scope.launch {
            val l = try {
                connect()
            } catch (e: Exception) {
                synchronized(lock) { connecting = false }
                _state.update { it.copy(loading = false, error = "Can't open the PC's files: ${e.message}") }
                return@launch
            }
            val keep = synchronized(lock) {
                connecting = false
                (wanted && !closed).also { if (it) link = l }
            }
            if (!keep) {
                l.close()
                _state.update { it.copy(loading = false) }
                return@launch
            }
            unshelve()
            val last = _state.value.path
            _state.update { it.copy(connected = true, paths = PcPaths(l.windows)) }
            try {
                // The host shows the user's own folder first, by itself.
                if (last.isNotEmpty()) l.send(readDir(last))
                while (true) handle(l, l.receive() ?: break)
            } catch (_: Exception) {
                // Reported below, like any other end of the connection.
            }
            drop(l)
        }
    }

    override fun leave() {
        synchronized(lock) { wanted = false }
        closeWhenIdle()
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        shelve()
        link?.let(::drop)
        scope.cancel()
    }

    /** The session lost its connection, so this one is most likely dead too. Copies can go on once it is back. */
    fun connectionLost() {
        link?.let(::drop)
    }

    /** Ends [l]; a transfer that is using it notices and fails. */
    private fun drop(l: FileLink) {
        val unexpected = synchronized(lock) {
            if (link !== l) return
            link = null
            wanted && !closed
        }
        l.close()
        _state.update {
            it.copy(connected = false, loading = false, error = if (unexpected) "The connection for files was lost." else "")
        }
    }

    private fun closeWhenIdle() {
        val idle = synchronized(lock) { !wanted && unfinished.get() == 0 }
        if (idle) link?.let(::drop)
    }

    // --- Folders ---

    override fun list(path: String) {
        val l = link ?: return
        _state.update { it.copy(loading = true, error = "") }
        scope.launch { runCatching { l.send(readDir(path)) } }
    }

    private fun readDir(path: String) = action { setReadDir(ReadDir.newBuilder().setPath(path)) }

    private fun handle(l: FileLink, msg: Message) {
        when (msg.unionCase) {
            Message.UnionCase.TEST_DELAY -> if (!msg.testDelay.fromClient) l.send(msg) // keeps the connection open
            Message.UnionCase.FILE_ACTION ->
                if (msg.fileAction.hasSendConfirm()) deliver(msg.fileAction.sendConfirm.id, msg)
            Message.UnionCase.FILE_RESPONSE -> {
                val r = msg.fileResponse
                when (r.unionCase) {
                    FileResponse.UnionCase.DIR -> if (r.dir.id == 0) show(r.dir) else deliver(r.dir.id, msg)
                    FileResponse.UnionCase.DIGEST -> deliver(r.digest.id, msg)
                    FileResponse.UnionCase.BLOCK -> deliver(r.block.id, msg)
                    FileResponse.UnionCase.DONE -> deliver(r.done.id, msg)
                    FileResponse.UnionCase.ERROR ->
                        if (r.error.id != 0) deliver(r.error.id, msg)
                        else _state.update { it.copy(loading = false, error = "Can't open this folder: ${r.error.error}") }
                    else -> {}
                }
            }
            else -> {}
        }
    }

    private fun show(dir: FileDirectory) {
        val files = dir.entriesList.map {
            val folder = it.entryType == FileType.Dir || it.entryType == FileType.DirLink || it.entryType == FileType.DirDrive
            RemoteFile(it.name, folder, it.size, it.modifiedTime)
        }.sortedWith(compareBy({ !it.isFolder }, { it.name.lowercase() }))
        _state.update { it.copy(loading = false, error = "", path = dir.path, files = files) }
    }

    // --- Transfers ---

    /** What to copy and how far it got, so that it can go on over a new connection. */
    internal class Job(
        val id: Int,
        /** On the PC. */
        val path: String,
        val folder: Boolean,
        /** To the PC: reads what to send. */
        val source: (() -> PhoneTree)? = null,
        /** From the PC: where to put a file, by its path in the folder ("" for a single file). */
        val place: ((String) -> SaveTarget)? = null,
    ) {
        /** Small, so a slow phone disk slows the PC down instead of filling the memory. */
        val inbox = ArrayBlockingQueue<Message>(16)
        @Volatile var cancelled = false
        /** The user's answer; for a folder it goes for all its files. */
        @Volatile var replace: Boolean? = null
        /** It was interrupted before, so there may be a part of a file on the other side. */
        var again = false

        // To the PC
        var tree: PhoneTree? = null
        /** The first file that the PC may not have finished saving. */
        var from = 0

        // From the PC
        val saved = HashSet<Triple<String, Long, Long>>()
        var part: Part? = null

        fun discardPart() {
            part?.let { runCatching { it.target.discard() } }
            part = null
        }
    }

    /** A file on the phone that is still being written. [key] is its name, size and date on the PC. */
    internal class Part(val key: Triple<String, Long, Long>, val target: SaveTarget) {
        var got = 0L
    }

    /** Copies that were interrupted when a session with one PC ended, for the next session with it. */
    class Shelf {
        private var kept = listOf<Leftover>()
        internal fun put(more: List<Leftover>) = synchronized(this) { kept = kept + more }
        internal fun take(): List<Leftover> = synchronized(this) { kept.also { kept = emptyList() } }
    }

    internal class Leftover(internal val job: Job, val transfer: Transfer)

    private class Cancelled : Exception()
    /** The PC gave up on the transfer itself, so it needn't be told. */
    private class RefusedByPc(reason: String) : Exception(reason)
    private class Lost : Exception("The connection was lost")

    private val unfinished = AtomicInteger()
    private val queue = Channel<Job>(Channel.UNLIMITED)
    /** Everything that is waiting, running or stopped. */
    private val jobs = ConcurrentHashMap<Int, Job>()
    @Volatile private var active: Job? = null
    @Volatile private var shelf: Shelf? = null

    init {
        scope.launch {
            for (job in queue) {
                val end = synchronized(job) { run(job) } // an ended session may still be letting go of it
                if (end != TransferState.STOPPED) jobs.remove(job.id)
                if (end == TransferState.DONE) showSent(job)
                unfinished.decrementAndGet()
                closeWhenIdle()
            }
        }
    }

    /** Takes over what an earlier session left unfinished. */
    private fun unshelve() {
        if (shelf != null) return
        val s = openShelf().also { shelf = it }
        val left = s.take()
        left.forEach { jobs[it.job.id] = it.job }
        _state.update { it.copy(transfers = it.transfers + left.map(Leftover::transfer)) }
    }

    /** Keeps unfinished copies for the next session with this PC. */
    private fun shelve() {
        val left = _state.value.transfers.mapNotNull { t ->
            val job = jobs[t.id]?.takeIf { !it.cancelled } ?: return@mapNotNull null
            job.again = true
            Leftover(job, t.copy(state = TransferState.STOPPED))
        }
        shelf?.put(left)
        _state.update { s -> s.copy(transfers = s.transfers.map { if (it.active) it.copy(state = TransferState.STOPPED) else it }) }
    }

    /** Reads the folder again when something was put into the one on screen. */
    private fun showSent(job: Job) {
        val s = _state.value
        if (job.source != null && !s.loading && s.paths.parent(job.path) == s.path) runCatching { link?.send(readDir(s.path)) }
    }

    override fun send(file: PhoneFile) = send(safeFileName(file.name), false, file.size) { PhoneTree(listOf(file)) }

    override fun send(folder: PhoneFolder) = send(safeFileName(folder.name), true, 0, folder.read)

    private fun send(name: String, folder: Boolean, size: Long, source: () -> PhoneTree) {
        val s = _state.value
        // Files can't be put beside the drives.
        if (s.path.isEmpty() || s.paths.windows && s.path == s.paths.top) return
        add(Job(ids.incrementAndGet(), s.paths.child(s.path, name), folder, source = source), name, size)
    }

    override fun fetch(file: RemoteFile, to: SaveTarget) = fetch(file, false) { to }

    override fun fetch(folder: RemoteFile, to: SaveFolder) = fetch(folder, true, to::file)

    private fun fetch(file: RemoteFile, folder: Boolean, place: (String) -> SaveTarget) {
        val s = _state.value
        add(Job(ids.incrementAndGet(), s.paths.child(s.path, file.name), folder, place = place), file.name, file.size)
    }

    private fun add(job: Job, name: String, size: Long) {
        if (closed) return
        jobs[job.id] = job
        _state.update {
            val new = Transfer(job.id, name, toPc = job.source != null, total = size)
            it.copy(transfers = (listOf(new) + it.transfers).let { all -> all.filterIndexed { i, t -> i < KEEP || t.unfinished } })
        }
        enqueue(job)
    }

    private fun enqueue(job: Job) {
        unfinished.incrementAndGet()
        queue.trySend(job)
    }

    override fun resume(id: Int) {
        val job = jobs[id] ?: return
        if (link == null || _state.value.transfers.none { it.id == id && it.state == TransferState.STOPPED }) return
        change(id) { it.copy(state = TransferState.WAITING, note = "") }
        enqueue(job)
    }

    override fun answer(id: Int, replace: Boolean) { jobs[id]?.replace = replace }

    override fun cancel(id: Int) {
        val job = jobs[id] ?: return
        job.cancelled = true
        if (active === job) return
        change(id) { it.copy(state = TransferState.CANCELLED) }
        // A waiting one is taken off the queue in its turn.
        scope.launch { synchronized(job) { job.discardPart() } }
    }

    override fun clearFinished() = _state.update { s -> s.copy(transfers = s.transfers.filter { it.unfinished }) }

    private fun change(id: Int, f: (Transfer) -> Transfer) =
        _state.update { s -> s.copy(transfers = s.transfers.map { if (it.id == id) f(it) else it }) }

    private fun run(job: Job): TransferState {
        if (job.cancelled) return TransferState.CANCELLED
        val l = link
        active = job
        var note = ""
        val end = try {
            if (l == null) throw Lost()
            change(job.id) { it.copy(state = TransferState.RUNNING) }
            note = if (job.source != null) upload(l, job, job.source) else download(l, job, job.place!!)
            TransferState.DONE
        } catch (e: Exception) {
            if (e !is RefusedByPc && e !is Lost) runCatching {
                l?.send(action { setCancel(FileTransferCancel.newBuilder().setId(job.id)) })
            }
            when {
                job.cancelled -> TransferState.CANCELLED
                e is Lost -> TransferState.STOPPED
                else -> {
                    note = e.message ?: "Something went wrong"
                    TransferState.FAILED
                }
            }
        } finally {
            active = null
            job.inbox.clear()
        }
        if (end == TransferState.STOPPED) job.again = true else job.discardPart()
        if (!closed) change(job.id) {
            it.copy(
                state = end, note = note,
                done = if (end == TransferState.DONE) maxOf(it.done, it.total) else it.done,
            )
        }
        return end
    }

    private fun deliver(id: Int, msg: Message) {
        val job = active?.takeIf { it.id == id } ?: return
        while (active === job && !job.cancelled && !job.inbox.offer(msg, 200, TimeUnit.MILLISECONDS)) { /* wait for room */ }
    }

    private fun push(l: FileLink, msg: Message) = try { l.send(msg) } catch (_: Exception) { throw Lost() }

    private fun checkRunning(l: FileLink, job: Job) {
        if (job.cancelled) throw Cancelled()
        if (link !== l) throw Lost()
    }

    /** No time limit: a dead connection is noticed by the read loop, and the user can cancel. */
    private fun next(l: FileLink, job: Job): Message {
        while (true) {
            if (job.cancelled) throw Cancelled()
            job.inbox.poll(200, TimeUnit.MILLISECONDS)?.let { return refusal(it) }
            if (job.inbox.isEmpty()) checkRunning(l, job)
        }
    }

    private fun refusal(msg: Message): Message {
        if (msg.hasFileResponse() && msg.fileResponse.hasError() && !msg.fileResponse.error.skipped)
            throw RefusedByPc(msg.fileResponse.error.error)
        return msg
    }

    private fun waitDone(l: FileLink, job: Job) {
        while (!next(l, job).let { it.hasFileResponse() && it.fileResponse.hasDone() }) { /* not yet */ }
    }

    /** @return a note for the user, usually empty. */
    private fun upload(l: FileLink, job: Job, read: () -> PhoneTree): String {
        val tree = job.tree ?: read().also { job.tree = it }
        val files = tree.files
        val separator = if (l.windows) "\\" else "/"
        fun onPc(path: String) = path.split('/').joinToString(separator, transform = ::safeFileName)
        val total = files.sumOf { it.size }
        change(job.id) { it.copy(total = total, files = if (job.folder) files.size else 0) }
        var alreadyThere = 0
        var left = 0

        if (files.isNotEmpty()) {
            // An empty entry name means the path is the file itself.
            val entries = files.map {
                FileEntry.newBuilder().setEntryType(FileType.File).setSize(it.size).setModifiedTime(it.modified)
                    .setName(if (job.folder) onPc(it.name) else "").build()
            }
            push(l, action {
                setReceive(
                    FileTransferReceiveRequest.newBuilder().setId(job.id).setPath(job.path)
                        .addAllFiles(entries).setFileNum(job.from).setTotalSize(total)
                )
            })
            val progress = Progress(job)
            for (i in 0 until job.from) progress.finish(files[i].size)
            var written = -1
            for (i in job.from until files.size) {
                val file = files[i]
                // The PC only goes on with a part of the file it is at, and that is only sure until
                // the first one is written. Later files start from the beginning.
                push(l, response {
                    setDigest(
                        FileTransferDigest.newBuilder().setId(job.id).setFileNum(i).setLastModified(file.modified)
                            .setFileSize(file.size).setIsResume(job.again && written < 0)
                    )
                })
                val answer = mayWrite(l, job, i, file.size)
                // This answer shows that all before it arrived. The PC finishes a file when the next one
                // starts, so the last one written isn't sure yet.
                job.from = if (written >= 0) written else i
                if (answer == null || answer == KEEP_THEIRS) {
                    if (answer == null) alreadyThere++ else left++
                    push(l, confirm(job.id, i, null)) // moves the PC on to the next file
                    progress.finish(file.size)
                    continue
                }
                file.open().use { input ->
                    skip(input, answer)
                    progress.add(answer)
                    val chunk = ByteArray(CHUNK)
                    while (true) {
                        checkRunning(l, job)
                        job.inbox.poll()?.let(::refusal)
                        val n = input.read(chunk)
                        push(l, block(job.id, i, chunk, maxOf(n, 0)))
                        if (n < 0) break
                        progress.add(n.toLong())
                    }
                }
                written = i
                progress.fileDone()
            }
            push(l, response { setDone(FileTransferDone.newBuilder().setId(job.id).setFileNum(files.size - 1)) })
            waitDone(l, job)
        }
        for (dir in tree.emptyFolders.ifEmpty { if (files.isEmpty()) listOf("") else emptyList() }) {
            val path = if (dir.isEmpty()) job.path else job.path + separator + onPc(dir)
            push(l, action { setCreate(FileDirCreate.newBuilder().setId(job.id).setPath(path)) })
            waitDone(l, job)
        }
        return when {
            left > 0 -> "Sent. The PC kept its own copy of ${count(left)}"
            files.isNotEmpty() && alreadyThere == files.size && !job.again -> "Already on the PC"
            else -> ""
        }
    }

    /**
     * Waits for the PC's go-ahead for file [i], and asks the user when one with that name is already there.
     * @return the byte to start from, null when the PC has this same file, or [KEEP_THEIRS].
     */
    private fun mayWrite(l: FileLink, job: Job, i: Int, size: Long): Long? {
        while (true) {
            val msg = next(l, job)
            if (msg.hasFileAction()) {
                val c = msg.fileAction.sendConfirm
                if (c.fileNum != i) continue
                return if (c.skip) null else 0
            }
            if (!msg.fileResponse.hasDigest() || msg.fileResponse.digest.fileNum != i) continue
            val digest = msg.fileResponse.digest
            if (digest.isIdentical && digest.transferredSize > 0) {
                val offset = digest.transferredSize.takeIf { it <= minOf(size, MAX_OFFSET) } ?: 0
                push(l, confirm(job.id, i, offset))
                return offset
            }
            if (digest.isIdentical) return null
            if (job.replace == null) {
                change(job.id) { it.copy(state = TransferState.ASKING) }
                while (job.replace == null) {
                    checkRunning(l, job)
                    Thread.sleep(100)
                }
                change(job.id) { it.copy(state = TransferState.RUNNING) }
            }
            if (job.replace == false) {
                if (job.folder) return KEEP_THEIRS
                job.cancelled = true
                throw Cancelled()
            }
            push(l, confirm(job.id, i, 0))
            return 0
        }
    }

    private fun skip(input: InputStream, bytes: Long) {
        var rest = bytes
        while (rest > 0) {
            val n = input.skip(rest)
            if (n > 0) rest -= n
            else if (input.read() >= 0) rest--
            else error("this file has changed")
        }
    }

    private fun download(l: FileLink, job: Job, place: (String) -> SaveTarget): String {
        // Always from the first file: the folder may have changed since the last try.
        push(l, action {
            setSend(
                FileTransferSendRequest.newBuilder().setId(job.id).setPath(job.path)
                    .setIncludeHidden(!job.folder).setSkipUnreadable(job.folder)
            )
        })
        var entries = emptyList<FileEntry>()
        var out: OutputStream? = null
        var unreadable = 0
        val progress = Progress(job)
        fun note() = when {
            unreadable > 0 -> "Saved, but ${count(unreadable)} couldn't be read"
            job.folder && entries.isEmpty() -> "There are no files in this folder"
            else -> ""
        }
        try {
            while (true) {
                val r = try {
                    next(l, job).let { if (it.hasFileResponse()) it.fileResponse else null } ?: continue
                } catch (e: RefusedByPc) {
                    // How the PC ends a copy of one file that we told it to leave out.
                    if (e.message == "skipped" && job.saved.isNotEmpty() && job.part == null) return note()
                    throw e
                }
                when (r.unionCase) {
                    FileResponse.UnionCase.DIR -> {
                        entries = r.dir.entriesList
                        change(job.id) {
                            it.copy(total = entries.sumOf { e -> e.size }, files = if (job.folder) entries.size else 0)
                        }
                    }
                    FileResponse.UnionCase.DIGEST -> {
                        val d = r.digest
                        val name = if (job.folder) checkNotNull(entries.getOrNull(d.fileNum)) { "the PC sent an unknown file" }.name else ""
                        val key = Triple(name, d.fileSize, d.lastModified)
                        if (key in job.saved) {
                            push(l, confirm(job.id, d.fileNum, null))
                            progress.finish(d.fileSize)
                            continue
                        }
                        out?.close()
                        val old = job.part?.takeIf { it.key == key && it.got <= MAX_OFFSET }
                        if (old == null) job.discardPart()
                        val part = old ?: Part(key, place(localPath(name, l.windows))).also { job.part = it }
                        out = part.target.open(part.got)
                        progress.add(part.got)
                        push(l, confirm(job.id, d.fileNum, part.got))
                    }
                    FileResponse.UnionCase.BLOCK -> {
                        val part = checkNotNull(job.part) { "the PC sent the file in the wrong order" }
                        val raw = r.block.data.toByteArray()
                        if (raw.isNotEmpty()) {
                            val data = if (!r.block.compressed) raw
                                else Zstd.unpack(raw, MAX_BLOCK) ?: error("the PC sent a damaged piece")
                            out!!.write(data)
                            part.got += data.size
                            progress.add(data.size.toLong())
                        } else {
                            check(part.got >= part.key.second) { "the file arrived incomplete" }
                            out!!.close()
                            out = null
                            part.target.keep()
                            job.part = null
                            job.saved += part.key
                            progress.fileDone()
                        }
                    }
                    FileResponse.UnionCase.ERROR -> { unreadable++; progress.fileDone() }
                    FileResponse.UnionCase.DONE -> {
                        check(job.part == null) { "the file arrived incomplete" }
                        return note()
                    }
                    else -> {}
                }
            }
        } finally {
            runCatching { out?.close() }
        }
    }

    /** A path from the PC in the phone's way, without anything that could lead out of the folder. */
    private fun localPath(name: String, windows: Boolean): String =
        (if (windows) name.replace('\\', '/') else name).split('/').filter { it.isNotEmpty() }.joinToString("/", transform = ::safeFileName)

    private fun count(files: Int) = if (files == 1) "1 file" else "$files files"

    /** Tells the user at most a few times a second. */
    private inner class Progress(private val job: Job) {
        private var done = 0L
        private var files = 0
        private var told = 0L

        fun add(bytes: Long) {
            done += bytes
            tell()
        }

        fun fileDone() {
            files++
            tell()
        }

        fun finish(bytes: Long) {
            done += bytes
            fileDone()
        }

        private fun tell() {
            val now = System.nanoTime()
            if (now - told < 200_000_000L) return
            told = now
            change(job.id) { it.copy(done = done, filesDone = files) }
        }
    }

    private companion object {
        /** Finished transfers beyond this many leave the list. */
        const val KEEP = 30
        const val CHUNK = 128 * 1024
        const val MAX_BLOCK = 4 * 1024 * 1024
        /** What fits in the message; a larger part starts again. */
        const val MAX_OFFSET = 0xFFFF_FFFFL
        const val KEEP_THEIRS = -1L

        /** Never the same in one run of the app, because copies can move to a later session. */
        val ids = AtomicInteger()

        fun action(build: FileAction.Builder.() -> Unit): Message =
            Message.newBuilder().setFileAction(FileAction.newBuilder().apply(build)).build()

        fun response(build: FileResponse.Builder.() -> Unit): Message =
            Message.newBuilder().setFileResponse(FileResponse.newBuilder().apply(build)).build()

        fun block(id: Int, fileNum: Int, data: ByteArray, length: Int) = response {
            setBlock(FileTransferBlock.newBuilder().setId(id).setFileNum(fileNum).setData(ByteString.copyFrom(data, 0, length)))
        }

        /** @param offset the byte to start from (despite the field's name), or null to leave the file out. */
        fun confirm(id: Int, fileNum: Int, offset: Long?) = action {
            val c = FileTransferSendConfirmRequest.newBuilder().setId(id).setFileNum(fileNum)
            setSendConfirm(if (offset == null) c.setSkip(true) else c.setOffsetBlk(offset.toInt()))
        }
    }
}
