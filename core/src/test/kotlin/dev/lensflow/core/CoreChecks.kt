package dev.lensflow.core

import java.io.*
import java.security.MessageDigest

/** Synthetic fixtures only. No external device, network, or Android APIs required. */
private val epoch=Epoch("demo-camera","session-1","card-A")
private val jpg=Asset(Ref(epoch,"store","DCIM/100CANON","a"),"IMG_001.JPG",Kind.JPEG,"rev-a",3,1001,"exposure-A",Protection.NO)
private val raw=Asset(Ref(epoch,"store","DCIM/100CANON","b"),"IMG_001.CR3",Kind.RAW,"rev-b",4,1001,"exposure-A",Protection.NO)
private val data=byteArrayOf(1,2,3)
private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).hex()
private class Src(val a:Asset=jpg, val payload:ByteArray=data, val complete:Boolean=true,
                  val receiptBytes:Long=payload.size.toLong(), val after:Asset?=a):SourcePort{
    var stats=0
    override fun stat(ref:Ref):Asset? { if(ref!=a.ref)return null;return if (++stats==1) a else after }
    override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt{
        check(ref==a.ref);payload.forEach { out.write(it.toInt()) };return ReadReceipt(receiptBytes,complete)
    }
}
private open class Stage:PendingStage {
    val tmp=ByteArrayOutputStream();var abandoned=false;var published=false
    override fun openWrite():OutputStream=tmp
    override fun openRead():InputStream=tmp.toByteArray().inputStream()
    override fun publish():String{check(!abandoned && !published);published=true;return "test:published"}
    override fun abandon(){check(!published);abandoned=true}
}
fun main(){
    var checks=0
    fun test(label:String,action:()->Unit){try {action();checks++;println("PASS $label")} catch(t:Throwable){throw AssertionError("FAIL $label",t)}}
    fun fail(src:Src,why:TransferFailure,stage:Stage=Stage(),quota:Long=200){
        check(TransferEngine.copy(src.a,src,stage,quota)==TransferResult.Failed(why))
        check(stage.abandoned && !stage.published)
    }
    test("LOCAL-REVIEW-01 old async trash verification never inherits later approval"){
        var now=100L;val gate=ReviewFence({now},1000)
        gate.issue("a",1,2);val a=gate.claim("a",1,2)!!
        now=1099;gate.issue("b",1,2);val b=gate.claim("b",1,2)!!
        now=1100;check(!gate.consume(a,1,2,true))
        check(gate.consume(b,1,2,true));check(!gate.consume(b,1,2,true))
    }
    test("LOCAL-REVIEW-02 expiry, reentry, object change, dismissal, background fail closed"){
        var now=100L;val g=ReviewFence({now},1000)
        fun arm():ReviewFence.Claim {g.issue("a",1,2);return g.claim("a",1,2)!!}
        val c=arm();check(g.claim("a",1,2)==null);now=1100;check(!g.consume(c,1,2,true))
        check(!g.consume(arm(),2,2,true));check(!g.consume(arm(),1,3,true))
        val d=arm();g.invalidate();check(!g.consume(d,1,2,true));check(!g.consume(arm(),1,2,false))
        g.issue("f",2,3);check(g.claim("f",1,3)==null && g.claim("f",2,2)==null)
    }
    test("BOOK-03 provider committed, journal completion fails: no second publication"){
        val dir=java.nio.file.Files.createTempDirectory("lf-settle").toFile()
        try {
            val first=QueueBook(dir);val j=first.enqueue(jpg,"private");first.start(j.id,jpg)
            var publishes=0;fun providerCommit(){publishes++};providerCommit()
            val e=runCatching {finishPublished { throw IOException("injected journal failure after commit") }}.exceptionOrNull()
            check(e is CommittedButUnrecorded)
            val restarted=QueueBook(dir)
            check(restarted.enqueue(jpg,"private").let{it.id==j.id && it.state==JobState.NEEDS_RECONCILE})
            check(runCatching{restarted.start(j.id,jpg)}.isFailure)
            check(restarted.settle(j.id,true).state==JobState.DONE && publishes==1)
        } finally {dir.deleteRecursively()}
    }
    test("BOOK-04 Activity recreation shares the still-live transaction owner"){
        val dir=java.nio.file.Files.createTempDirectory("lf-recreate").toFile()
        try{
            val a=QueueBook.shared(dir);val j=a.enqueue(jpg,"phone");a.start(j.id,jpg)
            val b=QueueBook.shared(File(dir,"."));check(a===b && b.all().single().state==JobState.RUNNING)
            check(runCatching {b.start(j.id,jpg)}.isFailure)
            a.record(j.id,TransferResult.NeedsReconcile)
            check(b.all().single().state==JobState.NEEDS_RECONCILE)
        } finally{dir.deleteRecursively()}
    }
    test("PAIR-01 explicit exposure maps to independent physical members"){check(pairAssets(listOf(raw,jpg)).single().members==listOf(jpg,raw))}
    test("PAIR-02 same stems without independent capture metadata are separate"){
        check(pairAssets(listOf(raw.copy(captureId=null),jpg.copy(captureId=null))).size==2)
    }
    test("PAIR-03 ambiguous 1:2 must not merge"){
        check(pairAssets(listOf(raw,jpg,jpg.copy(ref=jpg.ref.copy(locator="c")))).size==3)
    }
    test("PAIR-04 directory, card and revision boundaries"){
        for(r in listOf(raw.ref.copy(folder="another"),raw.ref.copy(epoch=epoch.copy(card="card-B"))))
            check(pairAssets(listOf(jpg,raw.copy(ref=r))).size==2)
        check(pairAssets(listOf(jpg,raw.copy(capturedAtMs=1002))).size==2)
    }
    test("PAIR-05 calibrated fine time, no cross-id guessing"){
        val j=jpg.copy(captureId=null,reliableSubsecondTime=true)
        val r=raw.copy(captureId=null,reliableSubsecondTime=true)
        check(pairAssets(listOf(j,r)).size==1 && pairAssets(listOf(j,raw)).size==2)
    }
    test("CAT-01 10k page commits, interrupted generation retains unseen"){
        val c=CatalogIndex();val g=c.begin(epoch)
        val rows=(1..10000).map{jpg.copy(ref=jpg.ref.copy(locator=it.toString()))}
        for(page in rows.chunked(128))c.addPage(g,page)
        c.finish(g,true);check(c.list(epoch).size==10000)
        val g2=c.begin(epoch);c.addPage(g2,rows.take(64));c.finish(g2,false)
        check(c.list(epoch).size==10000)
        val g3=c.begin(epoch);c.addPage(g3,rows.take(50));c.finish(g3,true)
        check(c.list(epoch).size==50 && c.snapshot(epoch,setOf(rows.first().ref)).single()==rows.first())
        check(runCatching{c.addPage(g,rows.take(1))}.isFailure)
    }
    test("TX-01 same bytes without independently known source hash not a verified backup"){
        val st=Stage();val events=mutableListOf<Long>()
        val v=TransferEngine.copy(jpg,Src(),st,10,onBytes={events+=it}) as TransferResult.Saved
        check(st.published && st.tmp.toByteArray().contentEquals(data) && v.bytes==3L &&
            v.proof==Proof.LENGTH_AND_LOCAL_READBACK && events==listOf(1L,2L,3L))
    }
    test("TX-02 independent source digest proof"){
        val a=jpg.copy(sourceSha256=digest(data))
        check((TransferEngine.copy(a,Src(a),Stage(),20) as TransferResult.Saved).proof==Proof.SOURCE_MATCH)
    }
    test("TX-03 unknown size, reliable boundary only"){
        val a=jpg.copy(bytes=null)
        check((TransferEngine.copy(a,Src(a),Stage(),20) as TransferResult.Saved).proof==Proof.RECEIPT_AND_LOCAL_READBACK)
        fail(Src(a,complete=false),TransferFailure.SHORT_OR_INCOMPLETE)
    }
    test("TX-04 short, excess, mismatching receipt"){
        fail(Src(payload=byteArrayOf(1)),TransferFailure.SHORT_OR_INCOMPLETE)
        fail(Src(payload=byteArrayOf(1,2,3,4)),TransferFailure.INVALID_SIZE)
        fail(Src(receiptBytes=4),TransferFailure.SHORT_OR_INCOMPLETE)
    }
    test("TX-05 bounded quota, >2GiB metadata not allocated"){
        fail(Src(jpg.copy(bytes=4_000_000_000)),TransferFailure.LIMIT)
        fail(Src(jpg.copy(bytes=null)),TransferFailure.LIMIT,quota=2)
    }
    test("TX-06 wrong source hash or changed bytes on destination"){
        fail(Src(jpg.copy(sourceSha256=digest(byteArrayOf(9,8,7)))),TransferFailure.SOURCE_DIGEST_MISMATCH)
        fail(Src(),TransferFailure.READBACK_MISMATCH,object:Stage(){override fun openRead()=byteArrayOf(9,8,7).inputStream()})
    }
    test("TX-07 exception on write-close; source revision changed midstream"){
        fail(Src(),TransferFailure.IO,object:Stage(){override fun openWrite():OutputStream=object:FilterOutputStream(tmp){override fun close(){throw IOException()}}})
        fail(Src(after=jpg.copy(revision="reused")),TransferFailure.SOURCE_CHANGED)
    }
    test("TX-08 commit uncertainty never cleans or republishes"){
        val st=object:Stage(){override fun publish():String{super.publish();throw IOException()}}
        check(TransferEngine.copy(jpg,Src(),st,20)==TransferResult.NeedsReconcile && st.published && !st.abandoned)
    }
    test("TX-09 user cancellation discards only stage"){
        val st=Stage();var cancel=false
        check(TransferEngine.copy(jpg,Src(),st,20,{cancel},{cancel=true})==TransferResult.Failed(TransferFailure.CANCELLED))
        check(st.abandoned && !st.published)
    }
    test("DEL-01 single JPEG removes no paired RAW, token not reusable"){
        val s=DemoDeleteSandbox(epoch,listOf(jpg,raw));val r=s.prepare(listOf(jpg))!!
        check(s.confirm(r.id,r.refs,true).single().state==DeleteState.VERIFIED_DEMO_DELETE)
        check(s.available()==listOf(raw) && s.confirm(r.id,r.refs,true).isEmpty())
    }
    test("DEL-02 reject warning dismissal, widened scope, stale identity"){
        for(mode in 0..2){
            val s=DemoDeleteSandbox(epoch,listOf(jpg,raw));val r=s.prepare(listOf(jpg))!!
            if(mode==2)s.changed(jpg.copy(revision="changed"))
            check(s.confirm(r.id,if(mode==1)listOf(jpg.ref,raw.ref) else r.refs,mode!=0).none{it.state==DeleteState.VERIFIED_DEMO_DELETE})
            check(s.journal().isEmpty() && s.available().size==2)
        }
    }
    test("DEL-03 protected, unknown, non-image, downloading, duplicate, empty scope"){
        for(a in listOf(jpg.copy(protection=Protection.YES),jpg.copy(protection=Protection.UNKNOWN),jpg.copy(kind=Kind.OTHER))){
            check(DemoDeleteSandbox(epoch,listOf(a)).prepare(listOf(a))==null)
        }
        val s=DemoDeleteSandbox(epoch,listOf(jpg));s.setBusy(jpg.ref,true)
        check(s.prepare(listOf(jpg))==null && s.prepare(listOf(jpg,jpg))==null && s.prepare(emptyList())==null)
    }
    test("DEL-04 partial/unknown outcome stops batch; no automatic retries"){
        val s=DemoDeleteSandbox(epoch,listOf(jpg,raw));val r=s.prepare(listOf(jpg,raw))!!
        val out=s.confirm(r.id,r.refs,true,0,DemoFault.DISCONNECT_AFTER_WRITE)
        check(out.map{it.state}==listOf(DeleteState.UNKNOWN_OUTCOME,DeleteState.NOT_SENT))
        check(s.available()==listOf(raw) && s.confirm(r.id,r.refs,true).isEmpty() && s.prepare(listOf(raw))==null)
    }
    test("DEL-05 expiry, card change, busy after review"){
        for(mode in 0..2){
            var time=100L;val s=DemoDeleteSandbox(epoch,listOf(jpg)){time}
            val r=s.prepare(listOf(jpg))!!
            when(mode){0->time+=60000;1->s.reconnect(epoch.copy(session="session-2"));2->s.setBusy(jpg.ref,true)}
            check(s.confirm(r.id,r.refs,true).none{it.state==DeleteState.VERIFIED_DEMO_DELETE} && s.journal().isEmpty())
        }
    }
    test("CACHE-01 leases protect active bytes, prevent eviction/twice-release"){
        val c=ByteLru<String,String>(8);check(c.put("a","A",5))
        val l=c.get("a")!!;check(!c.put("b","B",4) && !c.put("a","replace",2));c.trim();check(c.bytes==5L)
        l.close();l.close();check(c.put("b","B",4) && c.get("a")==null && c.bytes==4L)
        c.trim();check(c.bytes==0L)
    }
    test("QUEUE-01 bounded, deduplicated, promotes focus, no second active"){
        val q=SessionQueue<String,Int>(2);check(q.offer("p",1,WorkPriority.PREFETCH));check(q.offer("x",2,WorkPriority.EXPLICIT_TRANSFER))
        check(!q.offer("z",3,WorkPriority.FOCUSED) && q.offer("p",1,WorkPriority.FOCUSED))
        check(q.poll()!!.key=="p" && q.poll()==null);q.complete("p")
        check(q.offer("z",3,WorkPriority.PREFETCH));q.dropSpeculative();check(q.poll()!!.key=="x")
    }
    test("IMG-01 EXIF eight transforms and bounds"){
        val a=(1..8).map{sourcePoint(it,.25,.6)}
        check(a.distinct().size==8 && a[5]==.6 to .75 && a[7]==.4 to .25)
        check(sourcePoint(1,-1.0,3.0)==(0.0 to 1.0))
    }
    test("CAT-02 stable 10k paging, filter-bound cursors, unknown dates last"){
        val rows=(0 until 10000).map{jpg.copy(ref=jpg.ref.copy(locator="o"+it),captureId=null,capturedAtMs=if(it==0)null else it.toLong())}
        val w=CatalogWindow.create(rows,complete=false);var p=w.page(limit=237);val seen=mutableListOf<Ref>()
        do { check(!p.indexComplete);seen+=p.items.map{it.members.single().ref};val next=p.next?:break;p=w.page(next,237) }while(true)
        check(seen.size==10000 && seen.toSet().size==10000 && seen.last()==rows[0].ref)
        val cur=w.page(limit=1).next!!;check(runCatching{CatalogWindow.create(rows.take(2)).page(cur)}.isFailure)
    }
    test("CAT-03 member-specific saved/favorite/filename filters"){
        val q=CatalogQuery(kind=Kind.RAW,savedOnly=true)
        check(CatalogWindow.create(listOf(jpg,raw),q,saved=setOf(jpg.ref)).size==0)
        check(CatalogWindow.create(listOf(jpg,raw),q,saved=setOf(raw.ref)).page().items.single().members==listOf(raw))
        check(CatalogWindow.create(listOf(jpg,raw),CatalogQuery("nothing")).size==0)
    }
    test("BK-01 independent, local-only and stale ownership states"){
        val b=BackupRecord(jpg.ref,jpg.revision,3,digest(data),true,Proof.SOURCE_MATCH)
        fun prove(a:Asset=jpg,r:BackupRecord=b,buf:ByteArray=data)=BackupVerifier.check(a,r){buf.inputStream()}
        check(prove()==BackupState.INDEPENDENTLY_VERIFIED)
        check(prove(r=b.copy(proof=Proof.LENGTH_AND_LOCAL_READBACK))==BackupState.LOCALLY_SAVED)
        check(prove(r=b.copy(original=false))==BackupState.NO_MATCH && prove(buf=byteArrayOf(3,2,1))==BackupState.NO_MATCH)
        check(prove(a=jpg.copy(revision="changed"))==BackupState.NO_MATCH)
        check(BackupVerifier.check(jpg,b){throw IOException("revoked")}==BackupState.NO_MATCH)
    }
    test("BOOK-01 durable enqueue idempotency, identity-scoped start, process death reconciliation"){
        val dir=java.nio.file.Files.createTempDirectory("lensflow-queue-fixture-").toFile()
        try{
            val b=QueueBook(dir);val j=b.enqueue(jpg,"public-images");check(b.enqueue(jpg,"public-images").id==j.id)
            check(runCatching{ b.start(j.id,jpg.copy(ref=jpg.ref.copy(epoch=epoch.copy(card="swap")))) }.isFailure)
            b.start(j.id,jpg)
            // Simulated process death / fresh owner: never silently resume; provider may have committed.
            val fresh=QueueBook(dir);val recovered=fresh.all().single()
            check(recovered.state==JobState.NEEDS_RECONCILE && fresh.enqueue(jpg,"public-images").id==j.id)
            check(runCatching{fresh.start(j.id,jpg)}.isFailure)
            fresh.settle(j.id,true);check(QueueBook(dir).all().single().state==JobState.DONE)
            fresh.forgetCompleted(j.id);check(QueueBook(dir).all().isEmpty())
        }finally{dir.deleteRecursively()}
    }
    test("BOOK-02 receiving one terminal outcome; queue bounded; bad record not swallowed"){
        val dir=java.nio.file.Files.createTempDirectory("lensflow-queue-fixture-").toFile()
        try{
            val b=QueueBook(dir,2);val j=b.enqueue(jpg,"one");val k=b.enqueue(raw,"one")
            check(runCatching{b.enqueue(jpg,"two")}.isFailure);b.start(j.id,jpg)
            check(runCatching{b.start(k.id,raw)}.isFailure);b.record(j.id,TransferResult.NeedsReconcile)
            check(runCatching{b.record(j.id,TransferResult.Failed(TransferFailure.IO))}.isFailure)
            b.cancelQueued(k.id);b.forgetCompleted(k.id)
            val rec=dir.listFiles()!!.single();rec.writeBytes(byteArrayOf(0,0,42))
            check(runCatching{QueueBook(dir)}.isFailure)
        }finally{dir.deleteRecursively()}
    }
    test("BOOK-03 old completed descriptors reclaimed; unresolved never evicted; batch preflight") {
        val dir=java.nio.file.Files.createTempDirectory("lensflow-reclaim-").toFile()
        try {
            val b=QueueBook(dir,3)
            val unresolved=b.enqueue(jpg,"needs");b.start(unresolved.id,jpg);b.record(unresolved.id,TransferResult.NeedsReconcile)
            repeat(5){i->
                val j=b.enqueue(jpg,"completed-$i");b.cancelQueued(j.id)
            }
            val fresh=QueueBook(dir,3)
            check(fresh.all().size==3 && fresh.all().any{it.id==unresolved.id&&it.state==JobState.NEEDS_RECONCILE})
            val group=fresh.enqueueBatch(listOf(jpg,raw),"new")
            check(group.size==2 && group.map{it.batchId}.distinct().size==1 && group.first().batchId!=null)
            check(runCatching{fresh.enqueueBatch(listOf(jpg,raw),"overfull")}.isFailure)
            check(QueueBook(dir,3).all().size==3)
        }finally{dir.deleteRecursively()}
    }
    test("BOOK-04 compatible old LFQ1 descriptors remain readable") {
        val dir=java.nio.file.Files.createTempDirectory("lensflow-old-").toFile()
        try {
            val id=java.util.UUID.randomUUID()
            java.io.DataOutputStream(java.io.File(dir,"$id.lfjob").outputStream()).use{o->
                o.writeInt(0x4c465131)
                listOf(epoch.cameraId,epoch.session,epoch.card,jpg.ref.storage,jpg.ref.folder,jpg.ref.locator,jpg.revision,"old",JobState.DONE.name).forEach(o::writeUTF)
            }
            val book=QueueBook(dir,1)
            check(book.all().single().completedAtMs!=null)
            check(book.enqueue(jpg,"new").state==JobState.QUEUED)
        }finally{dir.deleteRecursively()}
    }
    checks+=protocolChecks()
    test("BOOK-05 reused existing publication receipt survives reopen") {
        val dir=java.nio.file.Files.createTempDirectory("lensflow-alias-").toFile()
        try {
            val book=QueueBook(dir);val r=book.enqueue(jpg,"dest")
            val prior=java.util.UUID.randomUUID()
            book.start(r.id,jpg)
            book.record(r.id,TransferResult.Saved("content://fixture/photo",2,"0".repeat(64),Proof.LENGTH_AND_LOCAL_READBACK),prior)
            check(QueueBook(dir).all().single().publishedReceiptId==prior)
        }finally{dir.deleteRecursively()}
    }
    test("IDENTITY-01 same name length time is not current original digest") {
        val old="a".repeat(64);val changed="b".repeat(64)
        val sameMetadata=jpg.copy(sourceSha256=null)
        check(!canReuseOriginalDigest(sameMetadata,old))
        check(!canReuseOriginalDigest(sameMetadata.copy(sourceSha256=changed),old))
        check(canReuseOriginalDigest(sameMetadata.copy(sourceSha256=old.uppercase()),old))
    }
    println("PASS: $checks synthetic JVM checks; no camera, Android, or third-party apps used.")
}
