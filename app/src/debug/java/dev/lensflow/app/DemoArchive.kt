package dev.lensflow.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Shader
import dev.lensflow.core.*
import java.io.OutputStream
import java.util.UUID

/** Synthetic images exist only in a debug flavor. No photographed or user material. */
internal object DemoArchive {
    val enabled = true
    fun create(): Pair<List<Asset>,SourcePort> {
        val epoch=Epoch("synthetic",UUID.randomUUID().toString(),"synthetic-card")
        val items=(0 until 12).map { i -> Asset(Ref(epoch,"demo","DCIM/DEMO",i.toString()),"LF_DEMO_%04d.JPG".format(i+1),Kind.JPEG,"demo-v1",capturedAtMs=1734919200000L-i*3600000L,protection=if(i==1) Protection.YES else Protection.NO) }
        return items to object:SourcePort {
            override fun stat(ref:Ref)=items.find { it.ref==ref }
            override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt {
                requireNotNull(stat(ref))
                val image=Bitmap.createBitmap(960,640,Bitmap.Config.ARGB_8888)
                val scene=ref.locator.toInt(); val cv=Canvas(image);val p=Paint(Paint.ANTI_ALIAS_FLAG)
                p.shader=LinearGradient(0f,0f,960f,640f,Color.HSVToColor(floatArrayOf((scene*25f+18)%360,.34f,.93f)),Color.rgb(37,59,72),Shader.TileMode.CLAMP)
                cv.drawRect(0f,0f,960f,640f,p);p.shader=null;p.color=Color.rgb(250,218,149);cv.drawCircle(645f,225f,55f,p)
                for (j in 0..3){val path=android.graphics.Path();path.moveTo(0f,640f);for(x in 0..960 step 12){ val y=310+58*j + 40*Math.sin(x/110.0+j+scene)+17*Math.sin(x/43.0+j);path.lineTo(x.toFloat(),y.toFloat())};path.lineTo(960f,640f);path.close();p.color=Color.rgb(83-j*15,102-j*15,101-j*12);cv.drawPath(path,p)}
                val bytes=java.io.ByteArrayOutputStream();try { check(image.compress(Bitmap.CompressFormat.JPEG,90,bytes)) }finally{image.recycle()}
                val data=bytes.toByteArray();out.write(data);return ReadReceipt(data.size.toLong(),true)
            }
        }
    }
}
