package com.netfile.app
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{NetFileApp()}}}
enum class Protocol{SMB,FTP}
data class RemoteEntry(val name:String,val directory:Boolean,val size:Long=0L)
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NetFileApp(){
 val ctx=LocalContext.current;val scope= rememberCoroutineScope()
 var proto by remember{mutableStateOf(Protocol.SMB)};var host by remember{mutableStateOf("")};var port by remember{mutableStateOf("445")};var share by remember{mutableStateOf("")};var user by remember{mutableStateOf("")};var pass by remember{mutableStateOf("")};var domain by remember{mutableStateOf("")};var path by remember{mutableStateOf("/")};var rows by remember{mutableStateOf(emptyList<RemoteEntry>())};var connected by remember{mutableStateOf(false)};var busy by remember{mutableStateOf(false)};var msg by remember{mutableStateOf("اطلاعات اتصال را وارد کنید")};var selected by remember{mutableStateOf<RemoteEntry?>(null)}
 suspend fun refresh(){rows=withContext(Dispatchers.IO){if(proto==Protocol.FTP)FtpGateway(host,port.toIntOrNull()?:21,user,pass).use{it.list(path)}else SmbGateway(host,share,domain,user,pass).use{it.list(path)}}}
 fun run(block:suspend()->Unit){scope.launch{busy=true;try{block()}catch(e:Exception){connected=false;msg=e.message?:"خطای نامشخص"}finally{busy=false}}}
 val upload=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->if(uri!=null&&connected)run{val name=ctx.contentResolver.query(uri,null,null,null,null)?.use{c->val i=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);if(i>=0&&c.moveToFirst())c.getString(i)else null}?:"upload.bin";withContext(Dispatchers.IO){val input=ctx.contentResolver.openInputStream(uri)?:error("فایل خوانده نشد");input.use{if(proto==Protocol.FTP)FtpGateway(host,port.toIntOrNull()?:21,user,pass).use{g->g.upload(path,name,it)}else SmbGateway(host,share,domain,user,pass).use{g->g.upload(path,name,it)}}};refresh();msg="آپلود انجام شد"}}
 val download=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri:Uri?->val item=selected;if(uri!=null&&item!=null&&connected)run{withContext(Dispatchers.IO){val out=ctx.contentResolver.openOutputStream(uri)?:error("فایل مقصد ساخته نشد");out.use{if(proto==Protocol.FTP)FtpGateway(host,port.toIntOrNull()?:21,user,pass).use{g->g.download(path,item.name,it)}else SmbGateway(host,share,domain,user,pass).use{g->g.download(path,item.name,it)}}};msg="دانلود انجام شد"}}
 MaterialTheme{Scaffold(topBar={TopAppBar(title={Text("abediNet")})}){pad->Column(Modifier.fillMaxSize().padding(pad).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
 Row{FilterChip(proto==Protocol.SMB,{proto=Protocol.SMB;port="445";connected=false;rows=emptyList()},label={Text("SMB")});Spacer(Modifier.width(8.dp));FilterChip(proto==Protocol.FTP,{proto=Protocol.FTP;port="21";connected=false;rows=emptyList()},label={Text("FTP")})}
 OutlinedTextField(host,{host=it},Modifier.fillMaxWidth(),label={Text("IP / Host")},singleLine=true)
 Row{OutlinedTextField(port,{port=it},Modifier.weight(1f),label={Text("Port")},singleLine=true);if(proto==Protocol.SMB)OutlinedTextField(share,{share=it},Modifier.weight(2f),label={Text("Share")},singleLine=true)}
 OutlinedTextField(user,{user=it},Modifier.fillMaxWidth(),label={Text("Username")},singleLine=true);OutlinedTextField(pass,{pass=it},Modifier.fillMaxWidth(),label={Text("Password")},singleLine=true,visualTransformation=PasswordVisualTransformation());if(proto==Protocol.SMB)OutlinedTextField(domain,{domain=it},Modifier.fillMaxWidth(),label={Text("Domain (optional)")},singleLine=true)
 OutlinedTextField(path,{path=it},Modifier.fillMaxWidth(),label={Text("Remote folder")},singleLine=true)
 Row{Button(enabled=!busy&&host.isNotBlank()&&(proto==Protocol.FTP||share.isNotBlank()),onClick={if(proto==Protocol.SMB)path="/";run{refresh();connected=true;msg="اتصال برقرار شد"}},modifier=Modifier.weight(1f)){Text(if(busy)"..." else "اتصال")};OutlinedButton(enabled=connected&&!busy,onClick={upload.launch(arrayOf("*/*"))}){Text("آپلود")}}
 Text(msg);Text("فایل‌ها و پوشه‌ها: ${rows.size}")
 LazyColumn(Modifier.weight(1f)){items(rows,key={it.name}){item->ListItem(headlineContent={Text(item.name)},leadingContent={Icon(if(item.directory)Icons.Default.Folder else Icons.Default.InsertDriveFile,null)},trailingContent={if(!item.directory)IconButton(onClick={selected=item;download.launch(item.name)}){Icon(Icons.Default.Download,"دانلود")}},modifier=Modifier.clickable(enabled=item.directory){path=path.trimEnd('/')+"/"+item.name;run{refresh()}});HorizontalDivider()}}
}}}}
