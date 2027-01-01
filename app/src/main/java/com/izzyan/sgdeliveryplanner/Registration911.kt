package com.izzyan.sgdeliveryplanner
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal class Registration911(private val prefs:SharedPreferences,private val client:TrafficClient909){
    var state by mutableStateOf("checking")
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
    var activated by mutableLongStateOf(0L)
    var last by mutableLongStateOf(0L)
    private var due=0L
    private var id=""
    suspend fun check(device:String,code:String?=null){
        if(busy || device.isBlank() || state=="testing")return
        if(id!=device){
            id=device
            due=0L
            last=prefs.getLong("last.$id",0L)
            activated=prefs.getLong("activated.$id",0L)
            state=if(last>0)"saved" else "checking"
        }
        if(code==null && System.currentTimeMillis()<due)return
        busy=true
        try{
            val result=client.registration911(code)
            due=System.currentTimeMillis()+120000L
            when(result){
                "required","revoked"->{state=result;message=""}
                "invalid"->{state="required";message="Invalid or expired code"}
                else->{
                    last=System.currentTimeMillis()
                    activated=result.toLongOrNull()?:0L
                    prefs.edit().putLong("activated.$id",activated).putLong("last.$id",last).apply()
                    state="active"
                    message=if(code!=null)"Activation Successful" else ""
                }
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){
            due=System.currentTimeMillis()+30000L
            message="Registration service unavailable. Retrying automatically."
            if(state=="active")state="saved"
        }finally{busy=false}
    }
}

@Suppress("DEPRECATION")
@Composable internal fun RegistrationPanel911(live:LiveTraffic909){
    val reg=live.registration
    val clip=LocalClipboardManager.current
    val scope=rememberCoroutineScope()
    val device=live.device
    if(device.isBlank())return
    val status=when(reg.state){
        "active"->"Registered"
        "saved"->"Registered (last confirmed)"
        "required"->"Activation required"
        "revoked"->"Revoked"
        "testing"->"Isolated testing · not registered"
        else->"Checking"
    }
    Text("Device Registration · "+status,color=PremiumGold)
    Text("Live Traffic Access · "+when(reg.state){
        "active"->"Activated"
        "revoked"->"Disabled"
        "required"->"Pending"
        "testing"->"Production disabled in test"
        else->"Unconfirmed"
    },color=Color.White)
    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Text("Device ID  "+device.take(6)+"…"+device.takeLast(6),color=Color.White)
        TextButton(onClick={clip.setText(AnnotatedString(device))}){Text("Copy",color=PremiumGold)}
    }
    Text("Activation Date · "+if(reg.activated>0)time909(reg.activated,true) else "—",color=Color.LightGray)
    Text("Last Authentication · "+time909(reg.last,true),color=Color.LightGray)
    if(reg.message.isNotBlank())Text(reg.message,color=PremiumGold)
    if(reg.state=="required" && live.enabled){
        var code by remember(device){mutableStateOf("")}
        OutlinedTextField(value=code,onValueChange={code=it.trim().lowercase().take(32)},
            label={Text("Activation code")},singleLine=true,
            visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),
            colors=OutlinedTextFieldDefaults.colors(focusedTextColor=Color.White,unfocusedTextColor=Color.White,unfocusedLabelColor=PremiumGold))
        Button(enabled=!reg.busy && code.matches(Regex("[0-9a-f]{32}")),onClick={
            val input=code
            code=""
            scope.launch{reg.check(device,input)}
        }){Text("Activate")}
    }
}