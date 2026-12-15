import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;

public class Main {
  static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
  static final int PORT = Integer.parseInt(env("PORT", "8080"));
  static final String BASE = "http://127.0.0.1:"+PORT;
  static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
  static String env(String k,String d){return System.getenv().getOrDefault(k,d);}
  static Connection db() throws SQLException {return DriverManager.getConnection(env("DB_URL","jdbc:postgresql://localhost:15432/ctv"),env("DB_USER","ctv"),env("DB_PASSWORD","ctv_local_demo"));}
  record Profile(String id,String name,int width,int height,List<String> codecs){}
  static final List<Profile> PROFILES=List.of(new Profile("legacy","Legacy OTT · 720p",1280,720,List.of("avc1","h264")),new Profile("standard","Standard OTT · 1080p",1920,1080,List.of("avc1","h264","vp9")),new Profile("modern","Modern OTT · 4K",3840,2160,List.of("avc1","h264","vp9","hevc","hvc1","av1")));
  static class Run {String id=UUID.randomUUID().toString(),createdAt=Instant.now().toString(),tag,device,adUnit,status,summary;long elapsedMs;List<Map<String,Object>> hops=new ArrayList<>(),media=new ArrayList<>(),issues=new ArrayList<>();}
  static void issue(Run r,String code,String message,String action){r.issues.add(Map.of("code",code,"message",message,"action",action));}
  static void send(HttpExchange x,int status,String type,byte[] data)throws IOException{x.getResponseHeaders().set("Content-Type",type);x.getResponseHeaders().set("X-Content-Type-Options","nosniff");x.sendResponseHeaders(status,data.length);try(var out=x.getResponseBody()){out.write(data);}}
  static void json(HttpExchange x,int status,Object o)throws IOException{send(x,status,"application/json; charset=utf-8",JSON.toJson(o).getBytes(StandardCharsets.UTF_8));}
  public static void main(String[] args)throws Exception{
    try(var c=db();var s=c.createStatement()){s.execute("CREATE TABLE IF NOT EXISTS runs(id UUID PRIMARY KEY, created_at TIMESTAMPTZ NOT NULL, device TEXT NOT NULL, ad_unit TEXT NOT NULL, status TEXT NOT NULL, result JSONB NOT NULL)");s.execute("CREATE INDEX IF NOT EXISTS runs_created ON runs(created_at DESC)");}
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",PORT),0);server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext("/",x->{try{route(x);}catch(IllegalArgumentException e){json(x,400,Map.of("error",e.getMessage()));}catch(Exception e){e.printStackTrace();json(x,500,Map.of("error","The operation failed. Check server logs and database availability."));}finally{x.close();}});server.start();System.out.println("CTV Debugger running at "+BASE);
  }
  static void route(HttpExchange x)throws Exception{
    String p=x.getRequestURI().getPath(),method=x.getRequestMethod();
    if(p.equals("/api/health")){try(var c=db();var s=c.createStatement()){s.execute("SELECT 1");}json(x,200,Map.of("status","ok","database","PostgreSQL"));return;}
    if(p.equals("/api/profiles")){json(x,200,PROFILES);return;}
    if(p.equals("/api/runs")&&method.equals("POST")){
      byte[] b=x.getRequestBody().readNBytes(16385);if(b.length>16384)throw new IllegalArgumentException("Request is too large");
      JsonObject q;try{q=JsonParser.parseString(new String(b,StandardCharsets.UTF_8)).getAsJsonObject();}catch(Exception e){throw new IllegalArgumentException("Expected a JSON object");}
      String tag=required(q,"tag"),device=required(q,"device"),unit=required(q,"adUnit");
      Profile profile=PROFILES.stream().filter(a->a.id.equals(device)).findFirst().orElseThrow(()->new IllegalArgumentException("Unknown profile"));validate(URI.create(tag));
      Run r=new Run();r.tag=tag;r.device=device;r.adUnit=unit;long start=System.nanoTime();trace(r,URI.create(tag),profile,new HashSet<>(),0,0);r.elapsedMs=(System.nanoTime()-start)/1000000;
      r.status=r.issues.isEmpty()?"PASS":"FAIL";r.summary=r.issues.isEmpty()?"Ad media matches this simulated device profile. Use playback to verify browser decoding.":r.issues.size()+" issue(s) need attention. Review the suggested fixes below.";
      try(var c=db();var s=c.prepareStatement("INSERT INTO runs VALUES (?::uuid,?::timestamptz,?,?,?,?::jsonb)")){s.setString(1,r.id);s.setString(2,r.createdAt);s.setString(3,device);s.setString(4,unit);s.setString(5,r.status);s.setString(6,JSON.toJson(r));s.executeUpdate();}json(x,201,r);return;
    }
    if(p.equals("/api/runs")&&method.equals("GET")){List<JsonElement> rows=new ArrayList<>();try(var c=db();var s=c.createStatement();var rs=s.executeQuery("SELECT result FROM runs ORDER BY created_at DESC LIMIT 100")){while(rs.next())rows.add(JsonParser.parseString(rs.getString(1)));}json(x,200,rows);return;}
    if(p.equals("/api/summary")){List<Object> rows=new ArrayList<>();try(var c=db();var s=c.createStatement();var rs=s.executeQuery("SELECT device,ad_unit,count(*),count(*) FILTER(WHERE status='FAIL') FROM runs GROUP BY device,ad_unit ORDER BY count(*) FILTER(WHERE status='FAIL') DESC")){while(rs.next())rows.add(Map.of("device",rs.getString(1),"adUnit",rs.getString(2),"runs",rs.getLong(3),"failures",rs.getLong(4)));}json(x,200,rows);return;}
    if(p.startsWith("/fixtures/")){fixture(x,p.substring(10));return;}
    if(p.startsWith("/api/")){json(x,405,Map.of("error","Unsupported endpoint or method"));return;}
    Path root=Path.of("public").toAbsolutePath().normalize(),file=root.resolve(p.equals("/")?"index.html":p.substring(1)).normalize();if(!file.startsWith(root)||!Files.isRegularFile(file)){json(x,404,Map.of("error","Not found"));return;}
    String type=p.endsWith(".js")?"text/javascript":p.endsWith(".css")?"text/css":p.endsWith(".mp4")?"video/mp4":"text/html; charset=utf-8";send(x,200,type,Files.readAllBytes(file));
  }
  static String required(JsonObject q,String key){if(!q.has(key)||!q.get(key).isJsonPrimitive()||!q.get(key).getAsJsonPrimitive().isString())throw new IllegalArgumentException("Missing string: "+key);String s=q.get(key).getAsString().trim();if(s.isEmpty()||s.length()>8192)throw new IllegalArgumentException("Invalid "+key);return s;}
  static void validate(URI u)throws Exception{if(!List.of("http","https").contains(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null)throw new IllegalArgumentException("Use an HTTP or HTTPS URL without credentials");if(u.getHost().equals("127.0.0.1")&&u.getPort()==PORT&&u.getPath().startsWith("/fixtures/"))return;for(InetAddress a:InetAddress.getAllByName(u.getHost()))if(a.isAnyLocalAddress()||a.isLoopbackAddress()||a.isLinkLocalAddress()||a.isSiteLocalAddress()||a.isMulticastAddress())throw new IllegalArgumentException("Private network destinations are blocked; use the built-in fixtures for local tests");}
  static String text(Element e,String name){NodeList n=e.getElementsByTagName(name);return n.getLength()==0?"":n.item(0).getTextContent().trim();}
  static int number(String s){try{return Integer.parseInt(s);}catch(Exception e){return 0;}}
  static void trace(Run r,URI uri,Profile profile,Set<String> seen,int depth,int sequence){
    if(depth>8||r.hops.size()>=32){issue(r,"WRAPPER_LIMIT","The ad chain exceeded the request limit.","Ask the ad partner to shorten the wrapper chain.");return;}
    if(!seen.add(uri.toString())){issue(r,"WRAPPER_LOOP","The ad tag points back to an earlier URL.","Remove the circular wrapper reference.");return;}
    long start=System.nanoTime();Map<String,Object> hop=new LinkedHashMap<>();hop.put("url",uri.toString());hop.put("depth",depth);r.hops.add(hop);
    try{
      validate(uri);var response=HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(2)).header("User-Agent","CTV-Debugger/1.0").GET().build(),HttpResponse.BodyHandlers.ofByteArray());hop.put("status",response.statusCode());hop.put("elapsedMs",(System.nanoTime()-start)/1000000);
      if(response.statusCode()>=300&&response.statusCode()<400){String loc=response.headers().firstValue("location").orElseThrow(()->new IOException("Redirect has no Location"));trace(r,uri.resolve(loc),profile,new HashSet<>(seen),depth+1,sequence);return;}
      if(response.statusCode()<200||response.statusCode()>=300){issue(r,"HTTP_ERROR","The ad server returned HTTP "+response.statusCode()+".","Check the tag URL and publisher permissions.");return;}
      byte[] body=response.body();if(body.length==0){issue(r,"EMPTY_RESPONSE","The ad server returned no content.","Check inventory targeting and whether the ad unit has an eligible creative.");return;}
      if(body.length>2_000_000)throw new IOException("VAST response exceeds 2 MB");
      DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);f.setFeature("http://xml.org/sax/features/external-general-entities",false);f.setFeature("http://xml.org/sax/features/external-parameter-entities",false);f.setXIncludeAware(false);f.setExpandEntityReferences(false);
      Document doc=f.newDocumentBuilder().parse(new ByteArrayInputStream(body));if(!doc.getDocumentElement().getTagName().equals("VAST"))throw new IOException("Expected VAST root");NodeList ads=doc.getDocumentElement().getElementsByTagName("Ad");
      if(ads.getLength()==0){issue(r,"NO_ADS","The VAST response contains no ads.","Check campaign eligibility, targeting, and available inventory.");return;}
      for(int i=0;i<ads.getLength();i++){Element ad=(Element)ads.item(i);int seq=number(ad.getAttribute("sequence"));if(seq==0)seq=sequence==0?i+1:sequence;String wrapper=text(ad,"VASTAdTagURI");if(!wrapper.isEmpty()){trace(r,uri.resolve(wrapper),profile,new HashSet<>(seen),depth+1,seq);continue;}
        NodeList files=ad.getElementsByTagName("MediaFile");boolean compatible=false;Set<String> reasons=new LinkedHashSet<>();
        for(int j=0;j<files.getLength();j++){Element m=(Element)files.item(j);String codec=m.getAttribute("codec").toLowerCase(Locale.ROOT);String type=m.getAttribute("type");int w=number(m.getAttribute("width")),h=number(m.getAttribute("height"));boolean resolution=w>0&&h>0&&w<=profile.width&&h<=profile.height;boolean supported=profile.codecs.stream().anyMatch(c->codec.equals(c)||codec.startsWith(c+"."));boolean ok=resolution&&supported&&type.equals("video/mp4");if(!resolution)reasons.add("RESOLUTION_MISMATCH");if(!supported)reasons.add(codec.isBlank()?"UNKNOWN_CODEC":"CODEC_MISMATCH");if(!type.equals("video/mp4"))reasons.add("UNSUPPORTED_MEDIA");compatible|=ok;
          r.media.add(Map.of("sequence",seq,"title",text(ad,"AdTitle"),"url",uri.resolve(m.getTextContent().trim()).toString(),"codec",codec,"type",type,"width",w,"height",h,"compatible",ok));
        }
        if(files.getLength()==0)issue(r,"NO_MEDIA","Ad "+seq+" has no playable media files.","Attach a linear video creative to this ad.");else if(!compatible)for(String reason:reasons)issue(r,reason,"Ad "+seq+" has no compatible rendition for "+profile.name+".","Supply an MP4 rendition with an explicit supported codec and dimensions within "+profile.width+" × "+profile.height+".");
      }
    }catch(HttpTimeoutException e){issue(r,"TIMEOUT","The ad server did not respond within 2 seconds.","Check partner latency or reduce the number of wrappers.");}catch(Exception e){issue(r,"INVALID_RESPONSE","The tag could not be resolved: "+e.getMessage(),"Check that the URL returns valid VAST XML and is publicly accessible.");}finally{hop.put("elapsedMs",(System.nanoTime()-start)/1000000);}
  }
  static String ad(int seq,String codec,int w,int h){return "<Ad sequence='"+seq+"'><InLine><AdSystem>CTV Demo</AdSystem><AdTitle>Demo creative "+seq+"</AdTitle><Creatives><Creative><Linear><Duration>00:00:03</Duration><MediaFiles><MediaFile delivery='progressive' type='video/mp4' codec='"+codec+"' width='"+w+"' height='"+h+"'>"+BASE+"/demo.mp4</MediaFile></MediaFiles></Linear></Creative></Creatives></InLine></Ad>";}
  static void fixture(HttpExchange x,String name)throws Exception{
    String xml;
    if(name.equals("timeout")){Thread.sleep(2600);xml="<VAST/>";}
    else if(name.equals("empty")){send(x,200,"application/xml",new byte[0]);return;}
    else if(name.equals("error")){send(x,503,"text/plain","Unavailable".getBytes());return;}
    else if(name.equals("malformed"))xml="<VAST><broken>";
    else if(name.equals("no-ads"))xml="<VAST version='4.2'/>";
    else if(name.equals("wrapper")||name.equals("loop"))xml="<VAST version='4.2'><Ad><Wrapper><VASTAdTagURI>"+BASE+"/fixtures/"+(name.equals("loop")?"loop":"pod")+"</VASTAdTagURI></Wrapper></Ad></VAST>";
    else if(name.equals("pod"))xml="<VAST version='4.2'>"+ad(1,"avc1",640,360)+ad(2,"avc1",640,360)+"</VAST>";
    else if(name.startsWith("seed-")){int n=number(name.substring(5));if(n<1||n>16)throw new IllegalArgumentException("Seed must be 1–16");xml="<VAST version='4.2'>"+ad(1,n<=8?"hevc":"avc1",n>8?3840:640,n>8?2160:360)+"</VAST>";}
    else{json(x,404,Map.of("error","Unknown fixture"));return;}
    send(x,200,"application/xml",xml.getBytes(StandardCharsets.UTF_8));
  }
}
