package com.netfile.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.BufferedOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.webkit.MimeTypeMap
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
                        } catch (e: SocketException) {
                            if (running.get()) throw e
                        }
                    }
                }
            } catch (_: Exception) {
                running.set(false)
            } finally {
                controlServer = null
            }
        }.also { it.name = "abediNet-FTP"; it.start() }
    }

    fun stop() {
        running.set(false)
        try { controlServer?.close() } catch (_: Exception) {}
        worker?.interrupt()
    }

    private fun rootDocs(): List<Pair<String, DocumentFile>> =
        roots.mapNotNull { (name, uri) ->
            DocumentFile.fromTreeUri(context, uri)?.let { name to it }
        }

    private fun resolve(path: String): DocumentFile? {
        val parts = path.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        var doc = rootDocs().firstOrNull { it.first.equals(parts[0], true) }?.second ?: return null
        for (part in parts.drop(1)) doc = doc.findFile(part) ?: return null
        return doc
    }

    private fun listPath(path: String): List<DocumentFile>? {
        if (path == "/") return rootDocs().map { it.second }
        val doc = resolve(path) ?: return null
        return if (doc.isDirectory) doc.listFiles().toList() else null
    }

    private fun openPassive(client: Socket, extended: Boolean): Pair<ServerSocket, String> {
        val address: InetAddress = client.localAddress
        val dataServer = ServerSocket().apply {
            reuseAddress = true
            bind(java.net.InetSocketAddress(address, 0), 1)
            soTimeout = 60000
        }
        val response = if (extended) {
            "229 Entering Extended Passive Mode (|||${dataServer.localPort}|)"
        } else {
            val octets = address.address.map { it.toInt() and 255 }
            val p = dataServer.localPort
            "227 Entering Passive Mode (${octets.joinToString(",")},${p / 256},${p % 256})"
        }
        return dataServer to response
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 0
            client.keepAlive = true
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
            fun reply(code: Int, message: String) {
                writer.write("$code $message\r\n")
                writer.flush()
            }

            var authenticated = false
            var pendingUser = ""
            var cwd = "/"
            var passive: ServerSocket? = null
            var renameFrom: String? = null
            reply(220, "abediNet FTP Server ready")

            try {
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val command = line.substringBefore(' ').uppercase(Locale.ROOT)
                    val arg = line.substringAfter(' ', "").trim()

                    when (command) {
                        "USER" -> {
                            pendingUser = arg
                            authenticated = false
                            reply(331, "Password required")
                        }
                        "PASS" -> {
                            authenticated = pendingUser == username && arg == password
                            if (authenticated) reply(230, "Login successful")
                            else reply(530, "Authentication failed")
                        }
                        "QUIT" -> { reply(221, "Goodbye"); break }
                        "SYST" -> reply(215, "UNIX Type: L8")
                        "FEAT" -> {
                            writer.write("211-Features\r\n EPSV\r\n PASV\r\n MLSD\r\n MLST type*;size*;modify*;\r\n SIZE\r\n MDTM\r\n UTF8\r\n211 End\r\n")
                            writer.flush()
                        }
                        "OPTS" -> reply(200, "UTF8 enabled")
                        "NOOP" -> reply(200, "OK")
                        "TYPE" -> reply(200, "Type set")
                        "STRU" -> reply(200, "File structure")
                        "MODE" -> reply(200, "Stream mode")
                        "PWD", "XPWD" -> reply(257, "\"$cwd\"")
                        "CWD", "XCWD" -> {
                            val next = normalize(cwd, arg)
                            if (next == "/" || resolve(next)?.isDirectory == true) {
                                cwd = next
                                reply(250, "Directory changed")
                            } else reply(550, "Directory not found")
                        }
                        "CDUP" -> {
                            cwd = cwd.substringBeforeLast('/', "").ifBlank { "/" }
                            reply(250, "Directory changed")
                        }
                        "PASV", "EPSV" -> {
                            try { passive?.close() } catch (_: Exception) {}
                            try {
                                val (dataServer, response) = openPassive(client, command == "EPSV")
                                passive = dataServer
                                writer.write(response + "\r\n")
                                writer.flush()
                            } catch (e: Exception) {
                                passive = null
                                reply(425, "Cannot open passive data port")
                            }
                        }
                        "LIST", "NLST", "MLSD" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val requested = arg.split(Regex("\\s+")).lastOrNull().orEmpty()
                            val target = normalize(cwd, requested.ifBlank { cwd })
                            val files = listPath(target)
                            if (files == null) { reply(550, "Directory unavailable"); continue }
                            val dataServer = passive
                            if (dataServer == null) { reply(425, "Use PASV or EPSV first"); continue }
                            reply(150, "Opening data connection")
                            try {
                                dataServer.accept().use { data ->
                                    val out = BufferedWriter(OutputStreamWriter(data.getOutputStream(), Charsets.UTF_8))
                                    for (f in files) {
                                        val fileName = f.name ?: continue
                                        val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date(f.lastModified()))
                                        val lineOut = when (command) {
                                            "NLST" -> fileName
                                            "MLSD" -> "type=${if (f.isDirectory) "dir" else "file"};size=${f.length()};modify=$stamp; $fileName"
                                            else -> {
                                                val date = SimpleDateFormat("MM-dd-yy  hh:mma", Locale.US).format(Date(f.lastModified()))
                                                if (f.isDirectory) "$date       <DIR>          $fileName"
                                                else "$date                   ${f.length()} $fileName"
                                            }
                                        }
                                        out.write(lineOut + "\r\n")
                                    }
                                    out.flush()
                                }
                                reply(226, "Transfer complete")
                            } catch (_: Exception) {
                                reply(425, "Data connection failed")
                            } finally {
                                try { dataServer.close() } catch (_: Exception) {}
                                passive = null
                            }
                        }
                        "MLST" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val f = resolve(normalize(cwd, arg))
                            if (f == null) reply(550, "Not found")
                            else {
                                val type = if (f.isDirectory) "dir" else "file"
                                val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date(f.lastModified()))
                                writer.write("250-Listing\r\n type=$type;size=${f.length()};modify=$stamp; ${f.name ?: "item"}\r\n250 End\r\n")
                                writer.flush()
                            }
                        }
                        "RETR", "STOR" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val target = normalize(cwd, arg)
                            val fileName = target.substringAfterLast('/')
                            val parentPath = target.substringBeforeLast('/', "").ifBlank { "/" }
                            val parent = resolve(parentPath)
                            val dataServer = passive
                            if (dataServer == null) { reply(425, "Use PASV or EPSV first"); continue }
                            if (fileName.isBlank() || parent?.isDirectory != true) {
                                reply(550, "Path unavailable")
                                try { dataServer.close() } catch (_: Exception) {}
                                passive = null
                                continue
                            }
                            if (command == "RETR") {
                                val file = resolve(target)
                                if (file == null || !file.isFile) {
                                    reply(550, "File not found")
                                    try { dataServer.close() } catch (_: Exception) {}
                                    passive = null
                                    continue
                                }
                            }
                            reply(150, "Opening binary data connection")
                            try {
                                dataServer.accept().use { data ->
                                    if (command == "RETR") {
                                        val file = resolve(target) ?: error("File not found")
                                        val input = context.contentResolver.openInputStream(file.uri) ?: error("Cannot read file")
                                        input.use { source ->
                                            val output = BufferedOutputStream(data.getOutputStream())
                                            source.copyTo(output)
                                            output.flush()
                                        }
                                    } else {
                                        val existing = parent.findFile(fileName)
                                        if (existing != null && !existing.delete()) error("Cannot replace existing file")
                                        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
                                        val file = parent.createFile(mime, fileName) ?: error("Cannot create file")
                                        val output = context.contentResolver.openOutputStream(file.uri, "w") ?: error("Cannot write file")
                                        output.use { sink ->
                                            data.getInputStream().copyTo(sink)
                                            sink.flush()
                                        }
                                    }
                                }
                                reply(226, "Transfer complete")
                            } catch (_: Exception) {
                                reply(550, "File transfer failed")
                            } finally {
                                try { dataServer.close() } catch (_: Exception) {}
                                passive = null
                            }
                        }
                        "SIZE" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val f = resolve(normalize(cwd, arg))
                            if (f?.isFile == true) reply(213, f.length().toString()) else reply(550, "Not found")
                        }
                        "MDTM" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val f = resolve(normalize(cwd, arg))
                            if (f?.isFile == true) reply(213, SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date(f.lastModified())))
                            else reply(550, "Not found")
                        }
                        "MKD", "XMKD" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val target = normalize(cwd, arg)
                            val parentPath = target.substringBeforeLast('/', "").ifBlank { "/" }
                            val parent = resolve(parentPath)
                            val created = if (parent == null && parentPath == "/") null else parent?.createDirectory(target.substringAfterLast('/'))
                            if (created != null) reply(257, "Directory created") else reply(550, "Cannot create directory here")
                        }
                        "DELE" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val f = resolve(normalize(cwd, arg))
                            if (f?.delete() == true) reply(250, "Deleted") else reply(550, "Cannot delete")
                        }
                        "RMD", "XRMD" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val f = resolve(normalize(cwd, arg))
                            if (f?.isDirectory == true && f.delete()) reply(250, "Directory removed") else reply(550, "Cannot remove directory")
                        }
                        "RNFR" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            renameFrom = normalize(cwd, arg)
                            if (resolve(renameFrom!!) != null) reply(350, "Ready for destination name") else reply(550, "Not found")
                        }
                        "RNTO" -> {
                            if (!authenticated) { reply(530, "Login first"); continue }
                            val from = renameFrom
                            val source = from?.let { resolve(it) }
                            val target = normalize(cwd, arg)
                            val parentPath = target.substringBeforeLast('/', "").ifBlank { "/" }
                            val parent = resolve(parentPath)
                            if (source != null && parent != null && source.parentFile?.uri == parent.uri && source.renameTo(target.substringAfterLast('/'))) reply(250, "Renamed")
                            else reply(550, "Rename failed")
                            renameFrom = null
                        }
                        "ABOR" -> { try { passive?.close() } catch (_: Exception) {}; passive = null; reply(226, "Transfer aborted") }
                        else -> reply(502, "Command not supported")
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { passive?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun normalize(current: String, input: String): String {
        if (input.isBlank()) return current
        val combined = if (input.startsWith("/")) input else current.trimEnd('/') + "/" + input
        val stack = mutableListOf<String>()
        combined.split('/').forEach {
            when (it) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                else -> stack.add(it)
            }
        }
        return "/" + stack.joinToString("/")
    }
}
