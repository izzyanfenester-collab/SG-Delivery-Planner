package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun readSellerFile(context:Context,uri:Uri):SellerImport {
 val input=context.contentResolver.openInputStream(uri)?:error("Cannot open route file")
 return input.use {stream->
  val bytes=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var total=0
  while(true){val n=stream.read(buffer);if(n<0)break;total+=n;require(total<=MAX_SELLER_ROUTE){"Route file exceeds 8 MB"};bytes.write(buffer,0,n)}
  readSellerRoute(bytes.toByteArray())
 }
}

@Composable internal fun SellerImportButton(vm:PlannerViewModel){
 val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.previewSellerFile(uri)}
 OutlinedButton(onClick={pick.launch(arrayOf("*/*"))}, enabled=!vm.busy, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Import Seller Route")}
}

@Composable internal fun SellerRoutePreview(vm:PlannerViewModel){
 val x=vm.sellerPreview?:return
 AlertDialog(onDismissRequest={vm.sellerPreview=null},title={Text("Seller route – locked order")},text={
  Column(Modifier.heightIn(max=380.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)){
   Text("Batch: ${x.route.batchId}\nRunner: ${x.route.runner}\nDate: ${x.route.date}\n${x.route.parcels.size} parcels • ${"%.1f".format(java.util.Locale.US,x.route.km)} km")
   Text("Compare the assigned runner and AWB sequence. Import saves a separate route without replacing delivery history. No optimization.")
   x.route.parcels.forEach{p->Text("%03d · %s · %s · %s".format(java.util.Locale.US,p.seq,p.awb,p.postal,p.customer),style=MaterialTheme.typography.bodySmall)}
  }
 },confirmButton={Button(onClick={vm.confirmSellerRoute(x)},enabled=!vm.busy){Text("Import route")}},dismissButton={TextButton(onClick={vm.sellerPreview=null},enabled=!vm.busy){Text("Cancel")}})
}

internal fun writeSellerResults(context:Context,plan:Plan):File{
 val batch=requireNotNull(plan.sellerBatchId){"Not a seller route"}
 val digest=requireNotNull(plan.sellerRouteSha)
 require(batch.matches(Regex("[A-Za-z0-9_-]{1,128}"))&&digest.matches(Regex("[0-9a-f]{64}"))&&plan.stops.size in 1..100)
 val store=OrderProofStore(context)
 val dir=File(context.cacheDir,"exports").apply{mkdirs()}
 val f=File.createTempFile("SG-Delivery-${batch.take(50)}-results-",".zip",dir)
 val photoFiles=linkedMapOf<String,File>()
 var total=0L
 try{
  val rows=plan.stops.mapIndexed{i,s->
   val o=requireNotNull(s.order)
   require(o.sellerSequence==i+1&&o.orderId==s.orderId&&o.sellerAwb!=null)
   val entries=mutableListOf<SellerProofResult>()
   fun include(id:String?,time:String?,kind:String){
    if(id==null)return
    val file=store.file(id)?:error("Missing $kind photo for stop ${i+1}")
    require(file.length() in 1..(16L*1024*1024)){"Proof too large at stop ${i+1}"}
    val h=sellerSHA(file.readBytes())
    val at=sellerResultTime(time);require(at.isNotBlank()){"Missing proof time"}
    if(h !in photoFiles){total+=file.length();require(total<=MAX_SELLER_RESULTS-2*1024*1024){"Results exceed 128 MB"};photoFiles[h]=file}
    entries.add(SellerProofResult(h,kind,at))
   }
   include(o.proofFileId,o.proofUploadedAt,"Delivery")
   include(o.paymentProofFileId,o.paymentProofUploadedAt,"Payment")
   val status=normalizedStatus(s.status)
   val at=sellerResultTime(if(status=="DELIVERED")s.completedAt else s.reviewedAt)
   val reason=listOfNotNull(s.holdReason,s.holdNote).joinToString(" · ")
   SellerResultRow(i+1,s.orderId,requireNotNull(o.sellerAwb),status,at,reason,entries)
  }
  val manifest=sellerGson.toJson(SellerResultManifest("SG-DELIVERY-RESULTS-1",batch,digest,rows)).toByteArray(Charsets.UTF_8)
  ZipOutputStream(f.outputStream().buffered()).use{z->
   fun put(name:String,bytes:ByteArray){z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()}
   put("results.json",manifest);put("results.sha256",sellerSHA(manifest).toByteArray(Charsets.UTF_8))
   photoFiles.forEach{(hash,file)->z.putNextEntry(ZipEntry("proofs/$hash"));file.inputStream().use{it.copyTo(z)};z.closeEntry()}
  }
  require(f.length()<=MAX_SELLER_RESULTS){"Results ZIP too large"}
  return f
 }catch(e:Exception){f.delete();throw e}
}

@Composable internal fun ShareSellerResultsButton(vm:PlannerViewModel,p:Plan){
 if(p.sellerBatchId==null)return
 val context=LocalContext.current
 val scope=rememberCoroutineScope()
 var working by remember(p.id){mutableStateOf(false)}
 var confirm by remember(p.id){mutableStateOf(false)}
 OutlinedButton(onClick={confirm=true},enabled=!vm.busy&&!working,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text(if(working)"Preparing results…" else "Share Delivery Results")}
 if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Share results with seller?")},text={Text("Includes delivery statuses, times and any proof photos for this batch. Share only with the assigned seller. Payment amounts will not be automatically confirmed.")},
  confirmButton={Button(onClick={confirm=false;working=true;scope.launch{try{
    val file=withContext(Dispatchers.IO){writeSellerResults(context,p)}
    val uri=FileProvider.getUriForFile(context,"${context.packageName}.excel-files",file)
    val intent=Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData=ClipData.newUri(context.contentResolver,"Delivery results",uri)
    context.startActivity(Intent.createChooser(intent,"Share delivery results with seller"))
   }catch(e:Exception){vm.message="Could not export results: "+(e.message?:"Try again")}finally{working=false}}}){Text("Share")}},dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
}
