package dev.lensflow.app.bridge

import java.io.*
import java.util.concurrent.CancellationException

/** Opt-in JPEG metadata-only derivative. Remove every APP1..APP15 and COM segment except
 * recognized color profile (ICC APP2) and Adobe APP14; preserve only a minimal EXIF orientation
 * field if it was present. Keep canonical JFIF header (no embedded thumbnails). The compressed scan bytes
 * are copied exactly, including progressive scans and restart markers. Does not remove clues in
 * image pixels, retained color profile, or media-system metadata. No input is modified. */
internal object JpegPrivacyCopy {
    const val MAX_BYTES=64L*1024*1024
    data class Result(val removed:Int,val orientation:Int?,val scans:Int)
    private val exif="Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
    private val icc="ICC_PROFILE\u0000".toByteArray(Charsets.US_ASCII)
    private val adobe="Adobe".toByteArray(Charsets.US_ASCII)
    private val jfif="JFIF\u0000".toByteArray(Charsets.US_ASCII)

    private fun ByteArray.starts(prefix:ByteArray)=size>=prefix.size && prefix.indices.all{this[it]==prefix[it]}
    private fun orientation(data:ByteArray):Int? {
        require(data.starts(exif)&&data.size>=14){"无法确认 EXIF 方向"}
        val off=6
        val little=data[off]==0x49.toByte()&&data[off+1]==0x49.toByte()
        require(little||(data[off]==0x4d.toByte()&&data[off+1]==0x4d.toByte())){"EXIF 字节序未知"}
        fun number(at:Int,n:Int):Long {
            require(at>=off&&at+n<=data.size)
            var v=0L;for(i in 0 until n){val pos=if(little)at+n-1-i else at+i;v=(v shl 8)or(data[pos].toLong()and 255L)}
            return v
        }
        require(number(off+2,2)==42L)
        val first=number(off+4,4);require(first in 8L..(data.size-off-2).toLong())
        val pos=off+first.toInt()
        val count=number(pos,2).toInt();require(count<=1024&&pos+2L+count*12L+4<=data.size)
        var value:Int?=null
        repeat(count){i->
            val p=pos+2+i*12
            if(number(p,2)==0x112L){require(value==null&&number(p+2,2)==3L&&number(p+4,4)==1L){"EXIF 方向有歧义"}
                val x=number(p+8,2).toInt();require(x in 1..8);value=x}
        }
        return value
    }
    private fun minimalExif(orientation:Int):ByteArray=exif+byteArrayOf(
        0x4d,0x4d,0,42,0,0,0,8, 0,1, 1,0x12,0,3,0,0,0,1,0,orientation.toByte(),0,0,0,0,0,0
    )
    private fun marker(out:OutputStream?,m:Int,payload:ByteArray?=null){
        out?.write(255);out?.write(m)
        if(payload!=null){val length=payload.size+2;out?.write(length ushr 8);out?.write(length and 255);out?.write(payload)}
    }
    /** The verify pass rejects any segment that would have been removed and enforces canonical
     * orientation-only EXIF. The scan grammar/EOI/trailing data/cancellation are checked on both passes. */
    fun process(input:InputStream,output:OutputStream?,verify:Boolean=false,cancelled:()->Boolean={false}):Result{
        val source=BufferedInputStream(input,64*1024)
        var count=0L
        fun next():Int {
            if((count and 65535L)==0L&&(cancelled()||Thread.currentThread().isInterrupted))throw CancellationException()
            val x=source.read();if(x>=0){count++;require(count<=MAX_BYTES){"JPEG隐私副本超过64MiB限制"}}
            return x
        }
        fun need():Int=next().also{if(it<0)throw EOFException("JPEG不完整")}
        fun payload():ByteArray{val n=(need() shl 8)or need();require(n>=2);return ByteArray(n-2){need().toByte()}}
        require(need()==255&&need()==216){"只支持有效 JPEG"}
        marker(output,216)
        var scan=false;var hasFrame=false;var scans=0;var removed=0;var seenExif=false;var seenJfif=false;var direction:Int?=null
        while(true){
            var m:Int
            if(scan){
                while(true){
                    val a=need()
                    if(a!=255){output?.write(a);continue}
                    var fillers=0
                    do{m=need();if(m==255)fillers++}while(m==255)
                    if(m==0||m in 208..215){
                        repeat(fillers+1){output?.write(255)};output?.write(m);continue
                    }
                    // JPEG permits FF fill preceding the next marker; it is not scan data.
                    repeat(fillers){output?.write(255)}
                    break
                }
                scan=false
            }else{
                require(need()==255){"无效 JPEG marker"}
                do{m=need()}while(m==255)
            }
            if(m==217){
                require(hasFrame&&scans>0&&next()==-1){"JPEG 含尾随数据或缺少图像扫描"}
                marker(output,m);break
            }
            require(m!=216&&m!=0&&m !in 208..215&&m!=1){"不支持的独立 JPEG marker"}
            val p=payload()
            when {
                m==224&&p.starts(jfif)->{
                    require(!seenJfif&&p.size>=14){"JFIF 头有歧义"};seenJfif=true
                    val w=p[12].toInt()and 255;val h=p[13].toInt()and 255
                    require(p.size==14+w*h*3){"JFIF 缩略图长度无效"}
                    val header=p.copyOf(14);header[12]=0;header[13]=0
                    if(verify)require(p.contentEquals(header)){"JFIF仍包含缩略图"}
                    else if(p.size!=14)removed++
                    marker(output,m,header)
                }
                m==225&&p.starts(exif)->{
                    require(!seenExif){"多个 EXIF 段，无法安全确认方向"};seenExif=true
                    direction=orientation(p)
                    if(verify){require(direction!=null&&p.contentEquals(minimalExif(direction!!))){"EXIF副本仍有额外字段"}}
                    else {
                        removed++
                        direction?.let{marker(output,m,minimalExif(it))}
                    }
                }
                m==226&&p.starts(icc)->{require(p.size>=14);marker(output,m,p)}
                m==238&&p.starts(adobe)->{require(p.size==12);marker(output,m,p)}
                m in 224..239||m==254->{require(!verify){"JPEG副本仍有待清理的元数据段"};removed++}
                m in setOf(192,193,194)->{require(!hasFrame&&p.size>=6){"不支持多个JPEG帧"};hasFrame=true;marker(output,m,p)}
                m==218->{require(hasFrame&&p.size>=6);marker(output,m,p);scans++;scan=true}
                m in setOf(196,219,221)->marker(output,m,p)
                else->error("不支持此JPEG扩展marker：$m")
            }
        }
        output?.flush()
        return Result(removed,direction,scans)
    }
}
