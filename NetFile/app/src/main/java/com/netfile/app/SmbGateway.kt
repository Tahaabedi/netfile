package com.netfile.app
import jcifs.CIFSContext
import jcifs.context.BaseContext
import jcifs.config.PropertyConfiguration
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
class SmbGateway(host:String,port:Int,domain:String,username:String,password:String):Closeable {
 private val context:CIFSContext
 private val rootUrl:String
 init { val props=Properties().apply{setProperty("jcifs.smb.client.minVersion","SMB202");setProperty("jcifs.smb.client.maxVersion","SMB311");setProperty("jcifs.smb.client.useSMB2Negotiation","true");setProperty("jcifs.smb.client.soTimeout","30000");setProperty("jcifs.smb.client.connTimeout","10000")}; context=BaseContext(PropertyConfiguration(props)).withCredentials(NtlmPasswordAuthenticator(domain,username,password)); rootUrl="smb://${host.trim('/')}:$port/" }
 private fun file(path:String):SmbFile {
  val clean=path.trimStart('/')
  val directoryPath=if(clean.isBlank()) "" else clean.trimEnd('/')+"/"
  return SmbFile(rootUrl+directoryPath,context)
 }
 fun list(path:String):List<RemoteEntry> = file(path).listFiles()
  .filterNot { it.name=="." || it.name==".." }
  .map{RemoteEntry(it.name.trimEnd('/'),it.isDirectory,if(it.isDirectory)0L else it.length())}
 fun upload(path:String,name:String,input:InputStream){val target=SmbFile(rootUrl+path.trim('/').let{if(it.isBlank())"" else "$it/"}+name,context);target.outputStream.use{out->input.copyTo(out)}}
 fun download(path:String,name:String,output:OutputStream){val target=SmbFile(rootUrl+path.trim('/').let{if(it.isBlank())"" else "$it/"}+name,context);target.inputStream.use{it.copyTo(output)}}
 override fun close(){}
}
