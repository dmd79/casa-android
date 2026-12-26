import me.synology.davidevinavil.mpd.*
import java.net.*
import kotlinx.coroutines.*
import org.json.*
fun ok(n:String,b:Boolean){ println((if(b)"ok   " else "FAIL ")+n) }
fun main()=runBlocking{
 val a=DzApi("127.0.0.1",6612){it.openConnection() as HttpURLConnection}
 val s0=a.status(null,0); println(s0); ok("fermo", !s0.active&&s0.track==null)
 ok("playlist",a.items("/my/playlists").let{it.size==6&&it[0].tracks==12}); ok("cerca",a.search("à b&c","track").size==10); ok("non disponibile",!a.items("/my/tracks")[3].available)
 ok("errore con testo", try{a.search("errore","track");false}catch(e:DzError){e.message=="Deezer non risponde alla ricerca"})
 val t=System.currentTimeMillis(); val w=async{a.status(s0.version,25)}; delay(500); val p=a.post("/play",JSONObject().put("type","playlist").put("id",2)); ok("play: carica",p.state=="loading"&&p.active)
 val n=w.await(); ok("attesa sbloccata ${System.currentTimeMillis()-t} ms",n.version!=s0.version&&System.currentTimeMillis()-t<1500)
 val x=a.status(n.version,25); println(x); ok("suona",x.state=="playing"&&x.track!!.title=="Canzone Deezer 2"&&x.rate==44100&&x.length==12)
 val j=launch{a.status(x.version,25)}; delay(400); val t2=System.currentTimeMillis(); j.cancelAndJoin(); ok("annullo subito ${System.currentTimeMillis()-t2} ms",System.currentTimeMillis()-t2<200)
 val (_,q)=a.queue(); ok("coda",q.size==12&&q[0].id==102L)
 ok("scade da solo", withTimeoutOrNull(300){a.status(x.version,25)}==null)
 ok("porta chiusa", try{DzApi("127.0.0.1",9){it.openConnection() as HttpURLConnection}.status(null,0);false}catch(e:java.io.IOException){true})
 System.exit(0)
}
