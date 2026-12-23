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
import net.ultraremote.app.files.RemoteFile
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.files.Transfer
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.files.safeFileName
import net.ultraremote.app.proto.FileAction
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
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * RustDesk's file messages, one file at a time.
 *
 * To the PC:   receive + digest →, ← confirm (or ← digest when the file exists), blocks + done →, ← done
 * To the phone: send →, ← digest, confirm →, ← blocks + done
 * Either way a file ends with an empty block, which is also what creates an empty file.
 *
 * @param connect opens the connection for files; blocks, and throws with a reason when it can't.
 */
class RustDeskFiles(private val connect: () -> FileLink) : RemoteFiles {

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
        synchronized(lock) { closed = true }
        link?.let(::drop)
        _state.update { s -> s.copy(transfers = s.transfers.map { if (it.active) it.copy(state = TransferState.CANCELLED) else it }) }
        scope.cancel()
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
                    FileResponse.UnionCase.DIR -> if (r.dir.id == 0) show(r.dir)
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

    private inner class Job(val id: Int, val path: String, val source: PhoneFile?, val target: SaveTarget?, val size: Long) {
        /** Small, so a slow phone disk slows the PC down instead of filling the memory. */
        val inbox = ArrayBlockingQueue<Message>(16)
        @Volatile var cancelled = false
        @Volatile var replace: Boolean? = null
    }

    private class Cancelled : Exception()
    /** The PC gave up on the transfer itself, so it needn't be told. */
    private class RefusedByPc(reason: String) : Exception(reason)

    private val ids = AtomicInteger()
    private val unfinished = AtomicInteger()
    private val queue = Channel<Job>(Channel.UNLIMITED)
    private val jobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    @Volatile private var active: Job? = null

    init {
        scope.launch {
            for (job in queue) {
                run(job)
                showSent(job)
                jobs.remove(job.id)
                unfinished.decrementAndGet()
                closeWhenIdle()
            }
        }
    }

    /** Reads the folder again when a file was put into the one on screen. */
    private fun showSent(job: Job) {
        val s = _state.value
        val sent = job.source != null && s.transfers.any { it.id == job.id && it.state == TransferState.DONE }
        if (sent && !s.loading && s.paths.parent(job.path) == s.path) runCatching { link?.send(readDir(s.path)) }
    }

    override fun send(file: PhoneFile) {
        val s = _state.value
        val name = safeFileName(file.name)
        // Files can't be put beside the drives.
        if (s.path.isEmpty() || s.paths.windows && s.path == s.paths.top) return
        add(Job(ids.incrementAndGet(), s.paths.child(s.path, name), file, null, file.size), name)
    }

    override fun fetch(file: RemoteFile, to: SaveTarget) {
        val s = _state.value
        add(Job(ids.incrementAndGet(), s.paths.child(s.path, file.name), null, to, file.size), file.name)
    }

    private fun add(job: Job, name: String) {
        if (closed) return
        unfinished.incrementAndGet()
        jobs[job.id] = job
        _state.update {
            val new = Transfer(job.id, name, toPc = job.source != null, total = job.size)
            it.copy(transfers = (listOf(new) + it.transfers).let { all -> all.filterIndexed { i, t -> i < KEEP || t.active } })
        }
        queue.trySend(job)
    }

    override fun answer(id: Int, replace: Boolean) { jobs[id]?.replace = replace }

    override fun cancel(id: Int) {
        val job = jobs[id] ?: return
        job.cancelled = true
        if (active !== job) change(id) { if (it.active) it.copy(state = TransferState.CANCELLED) else it }
    }

    override fun clearFinished() = _state.update { s -> s.copy(transfers = s.transfers.filter { it.active }) }

    private fun change(id: Int, f: (Transfer) -> Transfer) =
        _state.update { s -> s.copy(transfers = s.transfers.map { if (it.id == id) f(it) else it }) }

    private fun run(job: Job) {
        if (job.cancelled) return
        val l = link
        active = job
        var note = ""
        val end = try {
            if (l == null) error("the connection for files was lost")
            change(job.id) { it.copy(state = TransferState.RUNNING) }
            note = if (job.source != null) upload(l, job, job.source) else download(l, job, job.target!!)
            TransferState.DONE
        } catch (e: Exception) {
            if (e !is RefusedByPc) runCatching {
                l?.send(action { setCancel(FileTransferCancel.newBuilder().setId(job.id)) })
            }
            if (job.cancelled) TransferState.CANCELLED else {
                note = e.message ?: "Something went wrong"
                TransferState.FAILED
            }
        } finally {
            active = null
            job.inbox.clear()
        }
        if (!closed) change(job.id) { it.copy(state = end, note = note, done = if (end == TransferState.DONE) maxOf(it.done, it.total) else it.done) }
    }

    private fun deliver(id: Int, msg: Message) {
        val job = active?.takeIf { it.id == id } ?: return
        while (active === job && !job.cancelled && !job.inbox.offer(msg, 200, TimeUnit.MILLISECONDS)) { /* wait for room */ }
    }

    private fun checkRunning(l: FileLink, job: Job) {
        if (job.cancelled) throw Cancelled()
        check(link === l) { "the connection for files was lost" }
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
        if (msg.hasFileResponse() && msg.fileResponse.hasError()) throw RefusedByPc(msg.fileResponse.error.error)
        return msg
    }

    /** @return a note for the user, usually empty. */
    private fun upload(l: FileLink, job: Job, file: PhoneFile): String = file.open().use { input ->
        val entry = FileEntry.newBuilder().setEntryType(FileType.File).setSize(file.size).setModifiedTime(file.modified)
        // An empty entry name means the path is the file itself.
        l.send(action {
            setReceive(
                FileTransferReceiveRequest.newBuilder().setId(job.id).setPath(job.path).addFiles(entry).setTotalSize(file.size)
            )
        })
        l.send(response {
            setDigest(FileTransferDigest.newBuilder().setId(job.id).setLastModified(file.modified).setFileSize(file.size))
        })
        if (!mayWrite(l, job)) {
            l.send(action { setCancel(FileTransferCancel.newBuilder().setId(job.id)) })
            return "Already on the PC"
        }

        val progress = Progress(job)
        val chunk = ByteArray(CHUNK)
        while (true) {
            checkRunning(l, job)
            job.inbox.poll()?.let(::refusal)
            val n = input.read(chunk)
            l.send(block(job.id, chunk, maxOf(n, 0)))
            if (n < 0) break
            progress.add(n)
        }
        l.send(response { setDone(FileTransferDone.newBuilder().setId(job.id)) })
        while (!next(l, job).let { it.hasFileResponse() && it.fileResponse.hasDone() }) { /* wait until it is saved */ }
        ""
    }

    /** Waits for the PC's go-ahead, and asks the user when a file with that name is already there. */
    private fun mayWrite(l: FileLink, job: Job): Boolean {
        while (true) {
            val msg = next(l, job)
            if (msg.hasFileAction()) return !msg.fileAction.sendConfirm.skip
            if (!msg.fileResponse.hasDigest()) continue
            if (msg.fileResponse.digest.isIdentical) return false
            change(job.id) { it.copy(state = TransferState.ASKING) }
            while (job.replace == null) {
                checkRunning(l, job)
                Thread.sleep(100)
            }
            if (job.replace == false) { job.cancelled = true; throw Cancelled() }
            change(job.id) { it.copy(state = TransferState.RUNNING) }
            l.send(confirm(job.id))
            return true
        }
    }

    private fun download(l: FileLink, job: Job, target: SaveTarget): String {
        l.send(action { setSend(FileTransferSendRequest.newBuilder().setId(job.id).setPath(job.path).setIncludeHidden(true)) })
        var out: OutputStream? = null
        var size = 0L
        var got = 0L
        var kept = false
        val progress = Progress(job)
        try {
            while (true) {
                val r = next(l, job).let { if (it.hasFileResponse()) it.fileResponse else null } ?: continue
                when (r.unionCase) {
                    FileResponse.UnionCase.DIGEST -> if (out == null) {
                        size = r.digest.fileSize
                        change(job.id) { it.copy(total = size) }
                        out = target.open()
                        l.send(confirm(job.id))
                    }
                    FileResponse.UnionCase.BLOCK -> {
                        val raw = r.block.data.toByteArray()
                        val data = if (!r.block.compressed) raw
                            else Zstd.unpack(raw, MAX_BLOCK) ?: error("the PC sent a damaged piece")
                        checkNotNull(out) { "the PC sent the file in the wrong order" }.write(data)
                        got += data.size
                        progress.add(data.size)
                    }
                    FileResponse.UnionCase.DONE -> {
                        check(out != null && got >= size) { "the file arrived incomplete" }
                        out!!.close()
                        target.keep()
                        kept = true
                        return ""
                    }
                    else -> {}
                }
            }
        } finally {
            if (out != null && !kept) {
                runCatching { out!!.close() }
                runCatching { target.discard() }
            }
        }
    }

    /** Tells the user at most a few times a second. */
    private inner class Progress(private val job: Job) {
        private var done = 0L
        private var told = 0L

        fun add(bytes: Int) {
            done += bytes
            val now = System.nanoTime()
            if (now - told < 200_000_000L) return
            told = now
            change(job.id) { it.copy(done = done) }
        }
    }

    private companion object {
        /** Finished transfers beyond this many leave the list. */
        const val KEEP = 30
        const val CHUNK = 128 * 1024
        const val MAX_BLOCK = 4 * 1024 * 1024

        fun action(build: FileAction.Builder.() -> Unit): Message =
            Message.newBuilder().setFileAction(FileAction.newBuilder().apply(build)).build()

        fun response(build: FileResponse.Builder.() -> Unit): Message =
            Message.newBuilder().setFileResponse(FileResponse.newBuilder().apply(build)).build()

        fun block(id: Int, data: ByteArray, length: Int) = response {
            setBlock(FileTransferBlock.newBuilder().setId(id).setData(ByteString.copyFrom(data, 0, length)))
        }

        fun confirm(id: Int) =
            action { setSendConfirm(FileTransferSendConfirmRequest.newBuilder().setId(id).setOffsetBlk(0)) }
    }
}
