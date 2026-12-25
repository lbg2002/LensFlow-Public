package dev.lensflow.app

import dev.lensflow.core.Asset
import dev.lensflow.core.Kind
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Temporary collection is only metadata referencing actual local receipts. No media is moved,
 * copied, authorized or deleted. Preserve unavailable existing IDs until explicitly removed. */
internal object PickCollectionPolicy {
    const val LIMIT=10000
    fun update(previous:Set<String>,requested:Collection<String>,known:Set<String>,add:Boolean):Set<String>{
        val ids=requested.distinct()
        require(ids.isNotEmpty()&&ids.size<=200){"每次最多200个本地文件"}
        val next=if(add){
            require(ids.all{it in known}){"本地文件记录已变化"}
            previous+ids
        }else previous-ids.toSet()
        require(next.size<=LIMIT){"待挑选集合已满，请先移除不再需要的记录"}
        return next
    }
}

/** Nearby-photo suggestions are not a same-shot classifier or source-content proof.
 * The source may report metadata incorrectly; candidates remain manual, no auto-selection. */
internal object BurstEvidencePolicy {
    data class LocalEvidence(val id:String,val cameraKey:String,val captured:Instant)
    private val date=DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)
    fun parse(id:String,make:String?,model:String?,serial:String?,original:String?,subsec:String?,offset:String?):LocalEvidence?=runCatching{
        require(!make.isNullOrBlank()&&!model.isNullOrBlank()&&!serial.isNullOrBlank())
        require(make.length<=256&&model.length<=256&&serial.length<=256)
        require(original!=null&&original.length==19&&subsec!=null&&subsec.matches(Regex("[0-9]{3,9}"))&&offset!=null&&offset.matches(Regex("[+-][0-9]{2}:[0-9]{2}")))
        val local=LocalDateTime.parse(original,date).withNano(subsec.padEnd(9,'0').toInt())
        val instant=local.toInstant(ZoneOffset.of(offset))
        // Do not put the serial in the UI, persistent settings, logs or receipts.
        val key=MessageDigest.getInstance("SHA-256").digest(listOf(make,model,serial).joinToString("\u0000").toByteArray()).joinToString(""){"%02x".format(it.toInt()and 255)}
        LocalEvidence(id,key,instant)
    }.getOrNull()
    fun localCandidates(seed:LocalEvidence,items:Collection<LocalEvidence>):Set<String> =
        items.asSequence().filter{it.id!=seed.id&&it.cameraKey==seed.cameraKey&&
            runCatching{java.time.Duration.between(seed.captured,it.captured).toMillis() in -2000L..2000L}.getOrDefault(false)}
            .map{it.id}.take(32).toSet()
    fun cameraCandidates(seed:Asset,items:Collection<Asset>):List<Asset>{
        val seedTime=seed.capturedAtMs?:return emptyList()
        if(seed.kind!=Kind.JPEG||!seed.reliableSubsecondTime)return emptyList()
        return items.asSequence().filter{
            val time=it.capturedAtMs?:return@filter false
            it.ref!=seed.ref&&it.kind==Kind.JPEG&&it.reliableSubsecondTime&&
                it.ref.epoch==seed.ref.epoch&&it.ref.storage==seed.ref.storage&&it.ref.folder==seed.ref.folder&&
                runCatching{Math.subtractExact(time,seedTime) in -2000L..2000L}.getOrDefault(false)
        }
            .take(32).toList()
    }
}
