package dev.lensflow.app

import java.io.DataInputStream
import java.io.InputStream

/** Read only bounded JPEG header metadata. No pixel decode, persisted identifiers or metadata writes.
 * Reject ambiguous EXIF segments or malformed required fields; absence is not evidence of same camera. */
internal object JpegBurstExif {
    private const val HEADER_LIMIT=2*1024*1024
    private val signature=byteArrayOf(69,120,105,102,0,0)
    fun read(id:String,source:InputStream):BurstEvidencePolicy.LocalEvidence? = runCatching {
        val input=DataInputStream(source)
        require(input.readUnsignedShort()==0xffd8)
        var budget=HEADER_LIMIT-2
        var payload:ByteArray?=null
        repeat(128){
            require(input.readUnsignedByte()==0xff);budget--
            var marker=input.readUnsignedByte();budget--
            while(marker==0xff){require(budget>0);marker=input.readUnsignedByte();budget--}
            require(marker in 0xc0..0xfe && marker !in 0xd0..0xd9)
            val length=input.readUnsignedShort()-2
            budget-=2
            require(length>=0&&length<=budget)
            // The JPEG scan is not read. Metadata evidence comes only from header APP1.
            if(marker==0xda){
                require(length>=6)
                return payload?.let{parse(id,it)}
            }
            if(marker==0xe1){
                val data=ByteArray(length);input.readFully(data)
                if(data.size>=signature.size&&signature.indices.all{data[it]==signature[it]}){
                    require(payload==null)
                    payload=data.copyOfRange(signature.size,data.size)
                }
            }else{var remaining=length;while(remaining>0){val step=input.skipBytes(remaining);if(step>0)remaining-=step else {input.readUnsignedByte();remaining--}}}
            budget-=length
        }
        null
    }.getOrNull()

    private fun parse(id:String,bytes:ByteArray):BurstEvidencePolicy.LocalEvidence?{
        require(bytes.size>=8)
        val le=when{
            bytes[0]==73.toByte()&&bytes[1]==73.toByte()->true
            bytes[0]==77.toByte()&&bytes[1]==77.toByte()->false
            else->error("invalid TIFF byte order")
        }
        fun span(offset:Long,count:Long):Int{
            require(offset>=0&&count>=0&&offset<=bytes.size.toLong()&&count<=bytes.size-offset)
            return offset.toInt()
        }
        fun u16(offset:Long):Int{
            val p=span(offset,2)
            val a=bytes[p].toInt() and 255; val b=bytes[p+1].toInt() and 255
            return if(le) a or (b shl 8) else (a shl 8) or b
        }
        fun u32(offset:Long):Long{
            val p=span(offset,4)
            var out=0L
            repeat(4){i->out=(out shl 8) or (bytes[p+if(le)3-i else i].toLong() and 255)}
            return out
        }
        require(u16(2)==42)
        data class Entry(val type:Int,val count:Long,val value:Long)
        data class Directory(val start:Long,val end:Long,val entries:Map<Int,Entry>)
        fun directory(offset:Long,wanted:Set<Int>):Directory{
            require(offset>=8&&offset%2L==0L)
            val count=u16(offset);require(count<=1024)
            val end=offset+2+12L*count+4
            span(offset,end-offset)
            val fields=mutableMapOf<Int,Entry>()
            repeat(count){i->
                val p=offset+2+12L*i
                val tag=u16(p)
                if(tag in wanted){
                    require(tag !in fields)
                    fields[tag]=Entry(u16(p+2),u32(p+4),p+8)
                }
            }
            return Directory(offset,end,fields)
        }
        val root=directory(u32(4),setOf(0x010f,0x0110,0x8769))
        val ptr=root.entries[0x8769]?:return null
        require(ptr.type==4&&ptr.count==1L)
        val exif=directory(u32(ptr.value),setOf(0x9003,0x9291,0x9011,0xa431))
        require(root.end<=exif.start||exif.end<=root.start)
        fun ascii(e:Entry?):String?{
            e?:return null
            require(e.type==2&&e.count in 2L..257L)
            val offset=if(e.count<=4)e.value else u32(e.value)
            val p=span(offset,e.count)
            if(e.count>4){
                require(offset>=8)
                val end=offset+e.count
                require((end<=root.start||offset>=root.end)&&(end<=exif.start||offset>=exif.end))
            }
            val end=p+e.count.toInt()-1
            require(bytes[end]==0.toByte())
            require((p until end).all{(bytes[it].toInt() and 255) in 32..126})
            return bytes.copyOfRange(p,end).toString(Charsets.US_ASCII).trim().takeIf{it.isNotEmpty()}
        }
        return BurstEvidencePolicy.parse(id,ascii(root.entries[0x010f]),ascii(root.entries[0x0110]),ascii(exif.entries[0xa431]),
            ascii(exif.entries[0x9003]),ascii(exif.entries[0x9291]),ascii(exif.entries[0x9011]))
    }
}
