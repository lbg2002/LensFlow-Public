package dev.lensflow.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/**
 * Caller MUST first verify platform TLS and a supported Digest challenge on this exact origin.
 * No prefs, bundle, logs, clipboard or network here. Returned dialog is already shown.
 * The recipient owns the two CharArrays and must zero them after use; the application cannot
 * guarantee that a system/third-party IME keeps no internal copies.
 */
fun promptCameraLogin(
    activity:Activity, host:String, onCancel:()->Unit, onCredentials:(CharArray,CharArray)->Unit
):AlertDialog {
    check(Looper.myLooper()==Looper.getMainLooper())
    require(!activity.isFinishing && !activity.isDestroyed)
    require(host.length in 1..253 && host.all{it in 'a'..'z'||it in 'A'..'Z'||it in '0'..'9'||it in ".:-[]"})
    val pad=(20*activity.resources.displayMetrics.density).toInt()
    val box=LinearLayout(activity).apply{
        orientation=LinearLayout.VERTICAL;setPadding(pad,0,pad,0)
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture=View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled=false;isSaveFromParentEnabled=false
    }
    fun field(label:String,password:Boolean):EditText = EditText(activity).apply{
        hint=label;setSingleLine(true)
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or (if(password)EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT)
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
        importantForContentCapture=View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
        isSaveEnabled=false;isSaveFromParentEnabled=false
        filters=arrayOf(InputFilter.LengthFilter(256))
        box.addView(this)
    }
    val name=field("相机用户名",false)
    val pass=field("相机密码",true)
    val dialog=AlertDialog.Builder(activity)
        .setTitle("相机请求登录")
        .setMessage("系统已验证 $host 的 HTTPS 连接；该地址要求 Digest 登录；尚未确认机型。请核对机身显示的地址，凭据只用于本次连接，不会保存。")
        .setView(box).setNegativeButton("取消"){d,_->d.dismiss()}.setPositiveButton("连接",null).create()
    var submitted=false
    fun clear(){name.text.clear();pass.text.clear()}
    dialog.setOnDismissListener{clear();if(!submitted){submitted=true;onCancel()}}
    requireNotNull(dialog.window).addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.setOnShowListener {
        fun send(){
            if(submitted)return
            val u=name.text;val p=pass.text
            if(u.isEmpty()){name.error="请输入相机用户名";return}
            if(p.isEmpty()){pass.error="请输入相机密码";return}
            val user=CharArray(u.length);val secret=CharArray(p.length)
            TextUtils.getChars(u,0,u.length,user,0);TextUtils.getChars(p,0,p.length,secret,0)
            submitted=true;clear();dialog.dismiss()
            try{onCredentials(user,secret)}catch(t:Throwable){user.fill('\u0000');secret.fill('\u0000');throw t}
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{send()}
        pass.setOnEditorActionListener{_,action,_->if(action==EditorInfo.IME_ACTION_DONE){send();true}else false}
    }
    dialog.show()
    return dialog
}
