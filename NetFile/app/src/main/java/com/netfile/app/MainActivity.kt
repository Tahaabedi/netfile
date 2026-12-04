package com.netfile.app

import android.net.Uri
import android.content.Intent
import androidx.documentfile.provider.DocumentFile
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{AbediNetApp()}}}
data class RemoteEntry(val name:String,val directory:Boolean,val size:Long=0L)

private fun fileMime(name:String):String {
 val ext=name.substringAfterLast('.', "").lowercase()
 return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
}
private fun fileTypeLabel(name:String):String {
 val ext=name.substringAfterLast('.', "").uppercase()
 return if(ext.isBlank() || ext==name.uppercase()) "نوع نامشخص" else "فرمت $ext"
}
private fun sizeLabel(bytes:Long):String = when {
 bytes < 1024 -> "$bytes B"
 bytes < 1024*1024 -> String.format(java.util.Locale.US,"%.1f KB",bytes/1024.0)
 bytes < 1024L*1024*1024 -> String.format(java.util.Locale.US,"%.1f MB",bytes/(1024.0*1024))
 else -> String.format(java.util.Locale.US,"%.2f GB",bytes/(1024.0*1024*1024))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AbediNetApp(){
 val ctx=LocalContext.current
 val store= remember { ConnectionStore(ctx) }
 val scope= rememberCoroutineScope()
 var connections by remember { mutableStateOf(store.load()) }
 var active by remember { mutableStateOf<SavedConnection?>(null) }
 var rows by remember { mutableStateOf(emptyList<RemoteEntry>()) }
 var path by remember { mutableStateOf("/") }
 var busy by remember { mutableStateOf(false) }
 var message by remember { mutableStateOf("برای شروع یک حافظه شبکه‌ای اضافه یا جست‌وجو کنید.") }
 var showAdd by remember { mutableStateOf(false) }
 var protocol by remember { mutableStateOf("SMB") }
 var name by remember { mutableStateOf("") }
 var host by remember { mutableStateOf("") }
 var port by remember { mutableStateOf("445") }
 var username by remember { mutableStateOf("") }
 var password by remember { mutableStateOf("") }
 var domain by remember { mutableStateOf("") }
 var remotePath by remember { mutableStateOf("/") }
 var discovered by remember { mutableStateOf(emptyList<String>()) }
 var showFound by remember { mutableStateOf(false) }
 var selected by remember { mutableStateOf<RemoteEntry?>(null) }
 var showFtpSetup by remember { mutableStateOf(false) }
 var ftpRunning by remember { mutableStateOf(false) }
 var ftpRoot1 by remember { mutableStateOf<Uri?>(null) }
 var ftpRoot2 by remember { mutableStateOf<Uri?>(null) }
 var ftpRoot1Name by remember { mutableStateOf("Internal") }
 var ftpRoot2Name by remember { mutableStateOf("SDCard") }
 var ftpPort by remember { mutableStateOf("2121") }
 var ftpUser by remember { mutableStateOf("abedinet") }
 var ftpPass by remember { mutableStateOf("") }
 val pickFtpRoot1 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri:Uri? ->
   if(uri!=null){try{ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)}catch(_:Exception){};ftpRoot1=uri;ftpRoot1Name=DocumentFile.fromTreeUri(ctx,uri)?.name?: "Internal"}
 }
 val pickFtpRoot2 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri:Uri? ->
   if(uri!=null){try{ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)}catch(_:Exception){};ftpRoot2=uri;ftpRoot2Name=DocumentFile.fromTreeUri(ctx,uri)?.name?: "SDCard"}
 }
 fun startFtpServer(){
   val roots=listOfNotNull(ftpRoot1?.let{ftpRoot1Name to it},ftpRoot2?.let{ftpRoot2Name to it})
   if(roots.isEmpty()){message="ابتدا حداقل یک حافظه یا پوشه را انتخاب کنید";return}
   val p=ftpPort.toIntOrNull()
   if(p==null||p !in 1024..65535){message="پورت باید بین 1024 تا 65535 باشد";return}
   if(ftpUser.isBlank()||ftpPass.length<6){message="نام کاربری و رمز عبور حداقل ۶ کاراکتری وارد کنید";return}
   val intent=Intent(ctx,FtpServerService::class.java).apply{
     action=FtpServerService.ACTION_START
     putExtra(FtpServerService.EXTRA_PORT,p)
     putExtra(FtpServerService.EXTRA_USER,ftpUser)
     putExtra(FtpServerService.EXTRA_PASS,ftpPass)
     putStringArrayListExtra(FtpServerService.EXTRA_NAMES,ArrayList(roots.map{it.first}))
     putStringArrayListExtra(FtpServerService.EXTRA_URIS,ArrayList(roots.map{it.second.toString()}))
   }
   try{if(android.os.Build.VERSION.SDK_INT>=26)ctx.startForegroundService(intent)else ctx.startService(intent);ftpRunning=true;showFtpSetup=false;message="FTP Server روشن شد"}catch(e:Exception){message="خطا در راه‌اندازی FTP: ${e.message}"}
 }
 fun stopFtpServer(){
   try{ctx.startService(Intent(ctx,FtpServerService::class.java).setAction(FtpServerService.ACTION_STOP));ftpRunning=false;message="FTP Server متوقف شد"}catch(e:Exception){message="خطا در توقف سرور: ${e.message}"}
 }
 fun localWifiIp():String{
   return try{
     val wifi=ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
     val ip=wifi.connectionInfo.ipAddress
     if(ip==0) "IP نامشخص" else "${ip and 255}.${(ip shr 8) and 255}.${(ip shr 16) and 255}.${(ip shr 24) and 255}"
   }catch(_:Exception){"IP نامشخص"}
 }

 fun persist(list:List<SavedConnection>){connections=list;store.save(list)}
 fun report(block:suspend()->Unit){scope.launch{busy=true;try{block()}catch(e:Exception){message=e.message?: "خطای نامشخص"}finally{busy=false}}}
 suspend fun listFiles(c:SavedConnection,p:String):List<RemoteEntry> = withContext(Dispatchers.IO){
   if(c.protocol=="FTP") FtpGateway(c.host,c.port,c.username,c.password).use{it.list(p)}
   else SmbGateway(c.host,c.port,c.domain,c.username,c.password).use{it.list(p)}
 }
 fun connect(c:SavedConnection){report{val found=listFiles(c,c.remotePath);active=c;path=c.remotePath;rows=found;message="اتصال به ${c.name} برقرار شد"}}
 val upload=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
  val c=active
  if(uri!=null&&c!=null)report{
   val displayName=ctx.contentResolver.query(uri,null,null,null,null)?.use{cur->
    val i=cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
    if(i>=0&&cur.moveToFirst())cur.getString(i)else null
   }?: "upload"
   val mime=ctx.contentResolver.getType(uri)
   val extension=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
   val fileName=if(!displayName.contains('.')&&!extension.isNullOrBlank()) "$displayName.$extension" else displayName
   withContext(Dispatchers.IO){
    val input=ctx.contentResolver.openInputStream(uri)?:error("فایل از حافظه گوشی خوانده نشد")
    input.use{
     if(c.protocol=="FTP")FtpGateway(c.host,c.port,c.username,c.password).use{g->g.upload(path,fileName,it)}
     else SmbGateway(c.host,c.port,c.domain,c.username,c.password).use{g->g.upload(path,fileName,it)}
    }
   }
   rows=listFiles(c,path)
   message="آپلود فایل $fileName انجام شد"
  }
 }
 val download=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri:Uri?->val c=active;val item=selected;if(uri!=null&&c!=null&&item!=null)report{withContext(Dispatchers.IO){val out=ctx.contentResolver.openOutputStream(uri)?:error("فایل مقصد ساخته نشد");out.use{if(c.protocol=="FTP")FtpGateway(c.host,c.port,c.username,c.password).use{g->g.download(path,item.name,it)}else SmbGateway(c.host,c.port,c.domain,c.username,c.password).use{g->g.download(path,item.name,it)}}};message="دانلود انجام شد"}}

 MaterialTheme {
  Scaffold(topBar={TopAppBar(title={Text("abediNet")},navigationIcon={if(active!=null)IconButton(onClick={active=null;rows=emptyList();message="حافظه‌های شبکه‌ای"}){Icon(Icons.Default.ArrowBack,"بازگشت")}})}){padding->
   Column(Modifier.fillMaxSize().padding(padding).padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
    if(active==null){
      Text("Network Storage",style=MaterialTheme.typography.titleLarge)
      Text("حافظه‌های شبکه‌ای ذخیره‌شده",style=MaterialTheme.typography.bodyMedium)
      Card(Modifier.fillMaxWidth()){
       Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Text("FTP Server • اشتراک‌گذاری حافظه گوشی",style=MaterialTheme.typography.titleMedium)
        if(ftpRunning){
         Text("فعال: ftp://${localWifiIp()}:$ftpPort")
         Text("Username: $ftpUser")
         OutlinedButton(onClick={stopFtpServer()}){Text("Stop Server")}
        }else{
         Text("گوشی را به یک یا دو حافظه یا پوشه در شبکه تبدیل کنید.")
         Button(onClick={showFtpSetup=true}){Text("راه‌اندازی FTP Server")}
        }
       }
      }
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
       Button(onClick={showAdd=true;protocol="SMB";port="445";host="";name="";username="";password="";remotePath="/"}){Icon(Icons.Default.Add,null);Spacer(Modifier.width(5.dp));Text("Add")}
       OutlinedButton(enabled=!busy,onClick={report{message="در حال جست‌وجوی دستگاه‌های SMB...";discovered=NetworkDiscovery.findSmbHosts(ctx);showFound=true;message="جست‌وجو تمام شد: ${discovered.size} دستگاه پیدا شد"}}){Icon(Icons.Default.WifiFind,null);Spacer(Modifier.width(5.dp));Text("جست‌وجوی SMB")}
      }
      if(connections.isEmpty())Text("هنوز اتصالی ذخیره نشده است.")
      LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
       items(connections,key={it.id}){c->
        Card(Modifier.fillMaxWidth().clickable{connect(c)}){
         Row(Modifier.padding(12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
          Icon(if(c.protocol=="SMB")Icons.Default.Computer else Icons.Default.Cloud,null)
          Column(Modifier.weight(1f)){Text(c.name,style=MaterialTheme.typography.titleMedium);Text("${c.protocol} • ${c.host}${":${c.port}"}",style=MaterialTheme.typography.bodySmall)}
          IconButton(onClick={persist(connections.filterNot{it.id==c.id});message="اتصال حذف شد"}){Icon(Icons.Default.Delete,"حذف")}
         }
        }
       }
      }
    } else {
      Text(active!!.name,style=MaterialTheme.typography.titleLarge)
      Text("${active!!.protocol} • ${active!!.host}${":${active!!.port}"}")
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
       OutlinedButton(onClick={path=path.substringBeforeLast('/',"").ifBlank{"/"};report{rows=listFiles(active!!,path)}}){Text("بالا")}
       Button(onClick={upload.launch(arrayOf("*/*"))}){Text("آپلود")}
       OutlinedButton(onClick={report{rows=listFiles(active!!,path)}}){Text("تازه‌سازی")}
      }
      Text("مسیر: $path")
      LazyColumn(Modifier.weight(1f)){items(rows,key={it.name}){item->ListItem(headlineContent={Text(item.name)},supportingContent={if(!item.directory)Text("${fileTypeLabel(item.name)} • ${sizeLabel(item.size)}")},leadingContent={Icon(if(item.directory)Icons.Default.Folder else Icons.Default.InsertDriveFile,null)},trailingContent={if(!item.directory)IconButton(onClick={selected=item;download.launch(item.name)}){Icon(Icons.Default.Download,"دانلود")}},modifier=Modifier.clickable{if(item.directory){path=path.trimEnd('/')+"/"+item.name;report{rows=listFiles(active!!,path)}}else{selected=item;download.launch(item.name)}});HorizontalDivider()}}
    }
    if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
   }
  }
  if(showFtpSetup) AlertDialog(
   onDismissRequest={showFtpSetup=false},
   title={Text("راه‌اندازی FTP Server")},
   text={
    Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
     Text("یک یا دو محل را برای اشتراک‌گذاری انتخاب کنید.")
     OutlinedButton(onClick={pickFtpRoot1.launch(null)}){Text(if(ftpRoot1==null)"انتخاب حافظه داخلی یا پوشه اول" else "محل اول: $ftpRoot1Name")}
     OutlinedButton(onClick={pickFtpRoot2.launch(null)}){Text(if(ftpRoot2==null)"انتخاب کارت SD یا پوشه دوم" else "محل دوم: $ftpRoot2Name")}
     if(ftpRoot1!=null)TextButton(onClick={ftpRoot1=null}){Text("حذف محل اول")}
     if(ftpRoot2!=null)TextButton(onClick={ftpRoot2=null}){Text("حذف محل دوم")}
     OutlinedTextField(ftpPort,{ftpPort=it},label={Text("Port (پیش‌فرض 2121)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
     OutlinedTextField(ftpUser,{ftpUser=it},label={Text("نام کاربری")},singleLine=true)
     OutlinedTextField(ftpPass,{ftpPass=it},label={Text("رمز عبور (حداقل ۶ کاراکتر)")},singleLine=true,visualTransformation=PasswordVisualTransformation())
     Text("برای دسترسی کامل به حافظه، اندروید ممکن است انتخاب پوشه اصلی را محدود کند؛ در این صورت پوشه موردنظر را انتخاب کنید.",style=MaterialTheme.typography.bodySmall)
    }
   },
   confirmButton={TextButton(onClick={startFtpServer()}){Text("Start Server")}},
   dismissButton={TextButton(onClick={showFtpSetup=false}){Text("انصراف")}}
  )
  if(showAdd) AlertDialog(onDismissRequest={showAdd=false},title={Text("افزودن حافظه شبکه‌ای")},text={
   Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(protocol=="SMB",{protocol="SMB";port="445"},label={Text("SMB")});FilterChip(protocol=="FTP",{protocol="FTP";port="21"},label={Text("FTP")})}
    OutlinedTextField(name,{name=it},label={Text("نام نمایشی")},singleLine=true)
    OutlinedTextField(host,{host=it},label={Text("آدرس یا IP سرور")},singleLine=true)
    OutlinedTextField(port,{port=it},label={Text(if(protocol=="SMB")"Port (پیش‌فرض 445)" else "Port (پیش‌فرض 21)")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true)
    OutlinedTextField(username,{username=it},label={Text("Username (اختیاری)")},singleLine=true)
    OutlinedTextField(password,{password=it},label={Text("Password (اختیاری)")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
    if(protocol=="SMB")OutlinedTextField(domain,{domain=it},label={Text("Domain (اختیاری)")},singleLine=true)
    OutlinedTextField(remotePath,{remotePath=it},label={Text("مسیر اولیه")},singleLine=true)
   }
  },confirmButton={TextButton(onClick={
   if(name.isBlank()||host.isBlank()){message="نام و آدرس سرور را وارد کنید"}
   else {val c=SavedConnection(UUID.randomUUID().toString(),name,protocol,host,port.toIntOrNull()?:if(protocol=="SMB")445 else 21,"",username,password,domain,remotePath.ifBlank{"/"});persist(connections+c);showAdd=false;message="اتصال ذخیره شد"}
  }){Text("ذخیره")}},dismissButton={TextButton(onClick={showAdd=false}){Text("انصراف")}})
  if(showFound)AlertDialog(onDismissRequest={showFound=false},title={Text("دستگاه‌های SMB پیدا شده")},text={
   if(discovered.isEmpty())Text("دستگاهی با پورت SMB در شبکه پیدا نشد.")
   else LazyColumn(Modifier.heightIn(max=300.dp)){items(discovered){ip->ListItem(headlineContent={Text(ip)},supportingContent={Text("برای افزودن، IP را انتخاب کنید")},modifier=Modifier.clickable{host=ip;if(name.isBlank())name="SMB $ip";showFound=false;showAdd=true;protocol="SMB";port="445"})}}
  },confirmButton={TextButton(onClick={showFound=false}){Text("بستن")}})
 }
}
