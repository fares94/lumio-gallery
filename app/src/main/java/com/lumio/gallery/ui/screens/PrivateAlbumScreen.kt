package com.lumio.gallery.ui.screens

import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.lumio.gallery.data.PrivateVault
import com.lumio.gallery.data.VaultEntry
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun authenticateVault(activity: FragmentActivity, success:()->Unit, failure:(String)->Unit) {
    val allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (BiometricManager.from(activity).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) { failure("Set up a fingerprint or secure screen lock first");return }
    val prompt=BiometricPrompt(activity,ContextCompat.getMainExecutor(activity),object:BiometricPrompt.AuthenticationCallback(){
        override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){success()}
        override fun onAuthenticationError(errorCode:Int,errString:CharSequence){failure(errString.toString())}
    })
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Private album").setSubtitle("Unlock encrypted media").setAllowedAuthenticators(allowed).build())
}

@Composable
fun PrivateAlbumScreen(onBack:()->Unit,onChanged:()->Unit) {
    val context=LocalContext.current;val activity=context as? FragmentActivity
    val vault=remember{PrivateVault(context)};val scope=rememberCoroutineScope()
    var unlocked by remember{mutableStateOf(false)};var entries by remember{mutableStateOf(emptyList<VaultEntry>())};var message by remember{mutableStateOf("")};var selected by remember{mutableStateOf<VaultEntry?>(null)};var busy by remember{mutableStateOf(false)}
    fun unlock(){if(activity==null)return;authenticateVault(activity,{scope.launch{try{entries=withContext(Dispatchers.IO){vault.list()};unlocked=true;message=""}catch(e:Exception){message="Unlock failed: ${e.message}"}}},{message=it})}
    DisposableEffect(activity){if(activity==null)onDispose{} else {activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){unlocked=false;entries=emptyList();selected=null}};activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer);activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}}}
    LaunchedEffect(Unit){unlock()}
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()){
        ScreenHeader("Private album",if(unlocked)"${entries.size} encrypted items" else "Locked",onBack)
        if(message.isNotEmpty())Text(message,modifier=Modifier.padding(16.dp))
        if(!unlocked)Button(onClick={unlock()},modifier=Modifier.padding(16.dp)){Text("Unlock with fingerprint or device PIN")}
        else LazyColumn(contentPadding=PaddingValues(16.dp)){items(entries,key={it.id}){e->ListItem(headlineContent={Text(e.name)},supportingContent={Text(e.mime)},modifier=Modifier.clickable{selected=e})}}
    }
    val e=selected
    if(unlocked&&e!=null){
        val image by produceState<android.graphics.Bitmap?>(null,e){if(e.mime.startsWith("image/"))value=withContext(Dispatchers.IO){runCatching{vault.image(e)}.getOrNull()}}
        AlertDialog(onDismissRequest={selected=null},title={Text(e.name)},text={Column{image?.let{Image(it.asImageBitmap(),null,Modifier.fillMaxWidth().heightIn(max=320.dp),contentScale=ContentScale.Fit)};Text("Encrypted in the app. Restore to view outside the private album.")}},confirmButton={TextButton(enabled=!busy,onClick={busy=true;scope.launch{try{withContext(Dispatchers.IO){vault.restore(e)};entries=entries.filter{it.id!=e.id};selected=null;onChanged();message="Restored to Lumio folder"}catch(ex:Exception){message="Restore failed; unlock again if needed"}finally{busy=false}}}){Text("Restore")}},dismissButton={TextButton(onClick={selected=null}){Text("Close")}})
    }
}
