package com.izzyan.sgdeliveryplanner

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun LiveSyncButton(vm:PlannerViewModel){
 var open by remember{mutableStateOf(false)}
 var code by remember{mutableStateOf("")}
 OutlinedButton(onClick={open=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
  Text(if(vm.livePaired) "Live Sync · connected" else "Live Sync · pair with seller")
 }
 if(open)AlertDialog(onDismissRequest={open=false},title={Text("Live Sync · TESTING")},text={
  Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text(vm.liveStatus)
   Text("Receive optimized seller routes and send completed statuses, proof copies and summaries automatically. Manual route import, Optimize Route and Share Results remain available.")
   if(!vm.livePaired)OutlinedTextField(value=code,onValueChange={code=it.take(1000)},label={Text("Private one-time pairing code")},modifier=Modifier.fillMaxWidth(),maxLines=4,enabled=!vm.liveBusy)
   else Text("Received routes are available from History. Existing active routes are never replaced.")
  }
 },confirmButton={Button(onClick={if(vm.livePaired)vm.syncLive() else vm.pairLive(code);if(vm.livePaired)open=false},enabled=!vm.liveBusy&&(vm.livePaired||code.isNotBlank())){Text(if(vm.liveBusy)"Working…" else if(vm.livePaired)"Sync now" else "Pair once")}},dismissButton={TextButton(onClick={open=false}){Text("Close")}})
}
