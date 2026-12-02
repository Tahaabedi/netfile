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
class SmbGateway(host:String,share:String,domain:String,username:String,password:String):Closeable {
 private val context:CIFSContext
 private val rootUrl:String
 init { val props=Properties().apply{setProperty("jcifs.smb.client.minVersion","SMB2_02");setProperty("jcifs.smb.client.maxVersion","SMB3_11");setProperty("jcifs.smb.client.soTimeout","30000");setProperty("jcifs.smb.client.connTimeout","10000")}; context=BaseContext(PropertyConfiguration(props)).withCredentials(NtlmPasswordAuthenticator(domain,username,password)); rootUrl="smb://${host.trim('/')}/${share.trim('/')}/" }
 private fun file(path:String):SmbFile=SmbFile(rootUrl+path.trimStart('/'),context)
 fun list(path:String):List<RemoteEntry> = file(path).listFiles().map{RemoteEntry(it.name.trimEnd('/'),it.isDirectory,if(it.isDirectory)0L else it.length())}
 fun upload(path:String,name:String,input:InputStream){val target=SmbFile(rootUrl+path.trim('/').let{if(it.isBlank())"" else "$it/"}+name,context);target.outputStream.use{out->input.copyTo(out)}}
 fun download(path:String,name:String,output:OutputStream){val target=SmbFile(rootUrl+path.trim('/').let{if(it.isBlank())"" else "$it/"}+name,context);target.inputStream.use{it.copyTo(output)}}
 override fun close(){}
}
