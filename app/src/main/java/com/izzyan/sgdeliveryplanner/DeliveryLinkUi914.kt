package com.izzyan.sgdeliveryplanner

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DeliveryLinkDialog914(vm: PlannerViewModel) {
    var link by remember { mutableStateOf("") }
    var fp by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf<DeliveryBatch914?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    // A tapped HTTPS app link loads the protected preview automatically;
    // the explicit import confirmation protects drafts and active delivery routes.
    LaunchedEffect(vm.pendingDeliveryLink915) {
        val incoming = vm.pendingDeliveryLink915 ?: return@LaunchedEffect
        link = incoming
        batch = null
        loading = true
        error = ""
        try {
            batch = DeliveryLinkClient914().fetch(incoming)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.takeIf { it.length <= 180 && !it.contains("https://") }
                ?: "Could not load Delivery Link. Review the link and try again."
        } finally {
            loading = false
            if (vm.pendingDeliveryLink915 == incoming) vm.pendingDeliveryLink915 = null
        }
    }
    LaunchedEffect(Unit) {
        fp = withContext(Dispatchers.IO) { runCatching { Identity909.fingerprint() }.getOrDefault("") }
    }
    AlertDialog(
        onDismissRequest = { if(!loading)vm.deliveryLinkDialog914=false },
        title={ Text("Import Delivery Link • TESTING") },
        text={
            Column(Modifier.heightIn(max=470.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Use the assigned SG Delivery batch link. Only authorized testing devices can import.")
                if(fp.isNotBlank()) {
                    Text("Device ID: "+fp.take(12)+"…",style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={clipboard.setText(AnnotatedString(fp))}) { Text("Copy Device ID") }
                }
                OutlinedTextField(value=link,onValueChange={link=it;batch=null;error=""},label={Text("Delivery link")},
                    enabled=!loading,modifier=Modifier.fillMaxWidth(),singleLine=false,maxLines=3)
                if(loading) CircularProgressIndicator()
                batch?.let { b ->
                    Text("${b.orders.size} parcels • ${b.date}",style=MaterialTheme.typography.titleMedium)
                    Text("${b.start.displayName} → ${if(b.end.useLastDelivery) "Last Delivery" else b.end.location?.displayName}")
                    Text("All customer details and AWB references will be loaded. SG Delivery will calculate road routing automatically.")
                    for(o in b.orders.take(5)) Text("${o.postalCode}   ${o.customerName}   ${orderPayment(o)}  ${orderPrice(o)}")
                    if(b.orders.size>5)Text("+${b.orders.size-5} more parcels")
                }
                if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
            }
        },
        confirmButton={ Button(enabled=!loading&&!vm.busy&&link.isNotBlank(),onClick={
            val b=batch
            if(b!=null){error=vm.applyDeliveryBatch914(b).orEmpty()}
            else {
                loading=true;error=""
                scope.launch {
                    try { batch=DeliveryLinkClient914().fetch(link) }
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){error=e.message?.takeIf { it.length<=180 && !it.contains("https://") }?:"Could not load Delivery Link. Review the link and try again."}
                    finally { loading=false }
                }
            }
        }){Text(if(batch==null)"PREVIEW" else "IMPORT & PLAN")} },
        dismissButton={TextButton(enabled=!loading,onClick={vm.deliveryLinkDialog914=false}){Text("CANCEL")}}
    )
}
