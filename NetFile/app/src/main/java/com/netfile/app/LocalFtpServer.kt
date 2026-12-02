package com.netfile.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.OutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class LocalFtpServer(
    private val context: Context,
    private val port: Int,
    private val username: String,
    private val password: String,
    private val roots: List<Pair<String, Uri>>
) {
    private val running = AtomicBoolean(false)
    @Volatile private var controlServer: ServerSocket? = null
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread {
            try {
                ServerSocket(port).use { server ->
                    controlServer = server
                    while (running.get()) {
                        try {
                            val client = server.accept()
                            Thread { handle(client) }.start()
                        } catch (e: SocketException) { if (running.get()) throw e }
                    }
                }
            } catch (_: Exception) {
                running.set(false)
            }
        }.also { it.name = "abediNet-FTP"; it.start() }
    }

    fun stop() {
        running.set(false)
        try { controlServer?.close() } catch (_: Exception) {}
        worker?.interrupt()
    }

    private fun rootDocs(): List<Pair<String, DocumentFile>> =
        roots.mapNotNull { (name, uri) -> DocumentFile.fromTreeUri(context, uri)?.let { name to it } }

    private fun resolve(path: String): DocumentFile? {
        val parts = path.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        var doc = rootDocs().firstOrNull { it.first.equals(parts[0], true) }?.second ?: return null
        for (part in parts.drop(1)) doc = doc.findFile(part) ?: return null
        return doc
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 0
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
            fun reply(code: Int, text: String) { writer.write("$code $text\r\n"); writer.flush() }
            var authenticated = false
            var pendingUser = ""
            var cwd = "/"
            var passive: ServerSocket? = null
            reply(220, "abediNet FTP Server ready")
            try {
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val command = line.substringBefore(' ').uppercase(Locale.ROOT)
                    val arg = line.substringAfter(' ', "").trim()
                    when (command) {
                        "USER" -> { pendingUser = arg; reply(331, "Password required") }
                        "PASS" -> {
                            authenticated = username.isNotEmpty() && pendingUser == username && arg == password
                            if (authenticated) reply(230, "Login successful") else reply(530, "Authentication failed")
                        }
                        "QUIT" -> { reply(221, "Goodbye"); break }
                        "SYST" -> reply(215, "UNIX Type: L8")
                        "FEAT" -> { writer.write("211-Features\r\n PASV\r\n EPSV\r\n UTF8\r\n211 End\r\n"); writer.flush() }
                        "OPTS" -> reply(200, "OK")
                        "NOOP" -> reply(200, "OK")
                        "TYPE" -> reply(200, "Type set")
                        "PWD", "XPWD" -> reply(257, "\"$cwd\"")
                        "CWD", "XCWD" -> {
                            val next = normalize(cwd, arg)
                            val doc = resolve(next)
                            if (next == "/" || doc?.isDirectory == true) { cwd = next; reply(250, "Directory changed") }
                            else reply(550, "Directory not found")
                        }
                        "CDUP" -> { cwd = cwd.substringBeforeLast('/', "").ifBlank { "/" }; reply(200, "OK") }
                        "PASV", "EPSV" -> {
                            try { passive?.close() } catch (_: Exception) {}
                            passive = ServerSocket(0)
                            passive!!.soTimeout = 15000
                            if (command == "EPSV") reply(229, "Entering Extended Passive Mode (|||${passive!!.localPort}|)")
                            else {
                                val ip = client.localAddress.address
                                val octets = ip.map { it.toInt() and 255 }
                                val p = passive!!.localPort
                                reply(227, "Entering Passive Mode (${octets.joinToString(",")},${p / 256},${p % 256})")
                            }
                        }
                        "LIST", "NLST" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val target = normalize(cwd, arg.ifBlank { cwd })
                            val files = if (target == "/") rootDocs().map { it.second } else resolve(target)?.takeIf { it.isDirectory }?.listFiles()?.toList()
                            if (files == null) { reply(550, "Directory unavailable"); continue }
                            val dataServer = passive
                            if (dataServer == null) { reply(425, "Use PASV first"); continue }
                            reply(150, "Opening data connection")
                            try {
                                dataServer.accept().use { data ->
                                    val out = BufferedWriter(OutputStreamWriter(data.getOutputStream(), Charsets.UTF_8))
                                    for (f in files) {
                                        val stamp = SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date(f.lastModified()))
                                        val lineOut = if (command == "NLST") f.name ?: "item"
                                            else "${if (f.isDirectory) "drwxr-xr-xr-x" else "-rw-r--r--"} 1 ftp ftp ${f.length()} $stamp ${f.name ?: "item"}"
                                        out.write(lineOut + "\r\n")
                                    }
                                    out.flush()
                                }
                                reply(226, "Transfer complete")
                            } catch (_: Exception) { reply(425, "Data connection failed") }
                            finally { try { passive.close() } catch (_: Exception) {}; passive = null }
                        }
                        "RETR", "STOR" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val target = normalize(cwd, arg)
                            val parentPath = target.substringBeforeLast('/', "")
                            val fileName = target.substringAfterLast('/')
                            val dataServer = passive
                            if (dataServer == null || fileName.isBlank()) { reply(425, "Use PASV first"); continue }
                            val parent = resolve(parentPath)
                            if (parent == null || !parent.isDirectory) { reply(550, "Path unavailable"); continue }
                            reply(150, "Opening data connection")
                            try {
                                dataServer.accept().use { data ->
                                    if (command == "RETR") {
                                        val file = resolve(target)
                                        if (file == null || !file.isFile) throw IllegalStateException("File not found")
                                        context.contentResolver.openInputStream(file.uri)?.use { input -> input.copyTo(data.getOutputStream()) }
                                            ?: throw IllegalStateException("Cannot read file")
                                    } else {
                                        val existing = parent.findFile(fileName)
                                        if (existing != null) existing.delete()
                                        val file = parent.createFile("application/octet-stream", fileName) ?: throw IllegalStateException("Cannot create file")
                                        context.contentResolver.openOutputStream(file.uri, "w")?.use { output -> data.getInputStream().copyTo(output) }
                                            ?: throw IllegalStateException("Cannot write file")
                                    }
                                }
                                reply(226, "Transfer complete")
                            } catch (_: Exception) { reply(550, "Transfer failed") }
                            finally { try { passive.close() } catch (_: Exception) {}; passive = null }
                        }
                        "SIZE" -> { val f = resolve(normalize(cwd, arg)); if (f?.isFile == true) reply(213, f.length().toString()) else reply(550, "Not found") }
                        "MKD", "XMKD" -> {
                            val target = normalize(cwd, arg); val parent = resolve(target.substringBeforeLast('/', "")); val name = target.substringAfterLast('/')
                            if (parent?.createDirectory(name) != null) reply(257, "Directory created") else reply(550, "Cannot create directory")
                        }
                        "DELE" -> { val f = resolve(normalize(cwd, arg)); if (f?.delete() == true) reply(250, "Deleted") else reply(550, "Cannot delete") }
                        else -> reply(502, "Command not supported")
                    }
                }
            } catch (_: Exception) {
            } finally { try { passive?.close() } catch (_: Exception) {} }
        }
    }

    private fun normalize(current: String, input: String): String {
        if (input.isBlank()) return current
        val combined = if (input.startsWith("/")) input else current.trimEnd('/') + "/" + input
        val stack = mutableListOf<String>()
        combined.split('/').forEach { when (it) { "", "." -> Unit; ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex); else -> stack.add(it) } }
        return "/" + stack.joinToString("/")
    }
}
