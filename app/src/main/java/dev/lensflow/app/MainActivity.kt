package dev.lensflow.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.lensflow.app.ui.LensFlowApp

class MainActivity:ComponentActivity(){
    private lateinit var ctl:LensController
    private val pick=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){ uris-> if(::ctl.isInitialized) ctl.importUris(uris) }
    private val aceTree=registerForActivityResult(object:ActivityResultContracts.OpenDocumentTree(){
        override fun createIntent(context:android.content.Context,input:Uri?)=
            super.createIntent(context,input).apply { addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);flags=flags and android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION.inv() }
    }){ uri:Uri?->if(::ctl.isInitialized)ctl.onAceDirectoryPicked(uri)}
    private val tree=registerForActivityResult(ActivityResultContracts.OpenDocumentTree()){ uri:Uri?->if(uri!=null&&::ctl.isInitialized)ctl.chooseTree(uri)}
    private val repairTree=registerForActivityResult(ActivityResultContracts.OpenDocumentTree()){ uri:Uri?->if(uri!=null&&::ctl.isInitialized)ctl.chooseTree(uri,repair=true)}
    private val permission=LanPermissionRequest()
    private val lan=registerForActivityResult(ActivityResultContracts.RequestPermission()){permission.receive(it)}
    fun requestLan(permission:String,result:(Boolean)->Unit){this.permission.request(result){lan.launch(permission)}}
    private val updates=registerForActivityResult(ActivityResultContracts.OpenDocument()){u:Uri?->if(u!=null && ::ctl.isInitialized)ctl.inspectUpdate(u)}
    private val installAccess=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
        if(::ctl.isInitialized)ctl.onInstallAccessResult()
    }
    fun requestInstallAccess(){
        installAccess.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))
    }
    fun pickUpdate(){updates.launch(arrayOf("application/vnd.android.package-archive"))}
    private val trashResult=registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){ if(::ctl.isInitialized)ctl.reloadLocal() }
    fun trash(uris:List<Uri>){if(uris.isNotEmpty()){val pending=android.provider.MediaStore.createTrashRequest(contentResolver,uris,true)
        trashResult.launch(androidx.activity.result.IntentSenderRequest.Builder(pending.intentSender).build())}}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);enableEdgeToEdge()
        ctl=LensController(this,{pick.launch(arrayOf("image/*","application/octet-stream"))},{tree.launch(null)},{aceTree.launch(null)},{repairTree.launch(null)})
        setContent{ LensFlowApp(ctl.state,ctl::dispatch) }
        if(intent?.action=="dev.lensflow.VIEW_IMPORTED_BATCH")ctl.viewImportedBatch(ImportedBatchTicket.consume(intent.getStringExtra("ticket")))
        ctl.start()
    }
    override fun onResume(){super.onResume();if(::ctl.isInitialized){ctl.resumeForeground();permission.resume();ctl.reloadLocal();ctl.firstAcePrivacy()}}
    override fun onPause(){permission.pause();if(::ctl.isInitialized){ctl.pauseUpdates();ctl.cancelPendingShare()};super.onPause()}
    override fun onStop(){if(::ctl.isInitialized)ctl.pauseForeground();super.onStop()}
    override fun onDestroy(){permission.clear();if(::ctl.isInitialized)ctl.close();super.onDestroy()}
}
