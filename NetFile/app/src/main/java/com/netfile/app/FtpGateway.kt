package com.netfile.app
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
class FtpGateway(host:String,port:Int,username:String,password:String,ftps:Boolean=false):Closeable {
 private val client:FTPClient=if(ftps)FTPSClient("TLS",false) else FTPClient()
 init { client.connectTimeout=12000; client.defaultTimeout=12000; client.connect(host,port); check(client.login(username.ifBlank{"anonymous"},password)){"ورود FTP ناموفق بود: ${client.replyString}"}; client.enterLocalPassiveMode(); client.setFileType(FTP.BINARY_FILE_TYPE) }
 fun list(path:String):List<RemoteEntry> = client.listFiles(path.ifBlank{"/"}).filter{it.name!="."&&it.name!=".."}.map{RemoteEntry(it.name,it.isDirectory,it.size)}
 fun upload(path:String,name:String,input:InputStream){
  val directory=path.ifBlank{"/"}
  check(client.changeWorkingDirectory(directory)){"مسیر مقصد FTP در دسترس نیست: ${client.replyString}"}
  check(client.storeFile(name,input)){"آپلود FTP ناموفق بود: ${client.replyString}"}
 }
 fun download(path:String,name:String,output:OutputStream){
  val directory=path.ifBlank{"/"}
  check(client.changeWorkingDirectory(directory)){"مسیر فایل FTP در دسترس نیست: ${client.replyString}"}
  check(client.retrieveFile(name,output)){"دانلود FTP ناموفق بود: ${client.replyString}"}
 }
 override fun close(){try{if(client.isConnected){client.logout();client.disconnect()}}catch(_:Exception){}}
}
