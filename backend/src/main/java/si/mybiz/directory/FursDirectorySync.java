package si.mybiz.directory;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** Public business lists; no requests contain data from a MyBiz form. */
public final class FursDirectorySync {
 private static final long MAX_ARCHIVE=48L*1024*1024, MAX_MEMBER=128L*1024*1024, MAX_INDEX=96L*1024*1024;
 private static final String BASE="https://www.fu.gov.si/fileadmin/prenosi/DURS_zavezanci_";
 private static final Pattern POSTAL=Pattern.compile("^(.+?)(?:,\\s*|\\s+)([1-9][0-9]{3})\\s+([\\p{L}][\\p{L} .’'/-]{0,99})$");
 private static final Pattern TAX=Pattern.compile("[1-9][0-9]{7}");
 private static final HttpClient CLIENT=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
 private static final Path OUTPUT=Path.of("/app/partner-directory/index.tsv");

 public static void main(String[] args) throws InterruptedException {
  boolean once=args.length==1 && args[0].equals("--once");
  do {
   try {
    InputStream vat=null;
    try { vat=download("FO"); }
    catch(IOException ex) { System.err.println("FURS VAT source unavailable; business lookup can still refresh."); }
    boolean vatReady;
    try(var fo=vat;var companies=download("PO");var traders=download("DEJ")) {
     vatReady=refresh(OUTPUT,companies,traders,fo);
    }
    System.out.println("FURS partner directory refreshed.");
    if(vatReady)System.out.println("FURS VAT indicators for business records refreshed.");
    else if(once)System.exit(1);
    if (!once) Thread.sleep(Duration.ofHours(24));
   } catch(IOException ex) {
    System.err.println("FURS partner directory refresh failed; retained the previous index.");
    if (once) System.exit(1);
    Thread.sleep(Duration.ofMinutes(30));
   }
  } while(!once);
 }
 private static InputStream download(String code) throws IOException,InterruptedException {
  try{return downloadOnce(code);}
  catch(IOException first){
   Thread.sleep(Duration.ofSeconds(2));
   try{return downloadOnce(code);}
   catch(IOException second){return downloadRanges(code);}
  }
 }
 private static InputStream downloadRanges(String code) throws IOException,InterruptedException {
  // The official server advertises byte ranges. Resume by bounded pieces only
  // if whole-file transport repeatedly fails; never combine different versions.
  Path archive=Files.createTempFile("mybiz-furs-range-",".zip");
  Path chunk=Files.createTempFile("mybiz-furs-chunk-",".part");
  try{
   var probe=range(code,chunk,0,0,null);
   String modified=probe.headers().firstValue("Last-Modified").orElseThrow(()->new IOException("Missing source version"));
   var p=Pattern.compile("bytes 0-0/([0-9]{1,9})").matcher(probe.headers().firstValue("Content-Range").orElse(""));
   if(probe.statusCode()!=206||!p.matches()||Files.size(chunk)!=1)throw new IOException("Unexpected source range");
   long size=Long.parseLong(p.group(1)), part=500_000;
   if(size<1||size>MAX_ARCHIVE)throw new IOException("Invalid source size");
   try(var out=Files.newOutputStream(archive,StandardOpenOption.TRUNCATE_EXISTING)){
    for(long start=0;start<size;start+=part){
     long end=Math.min(start+part-1,size-1);
     var response=range(code,chunk,start,end,modified);
     if(response.statusCode()!=206
        ||!response.headers().firstValue("Last-Modified").orElse("").equals(modified)
        ||!response.headers().firstValue("Content-Range").orElse("").equals("bytes "+start+"-"+end+"/"+size)
        ||Files.size(chunk)!=end-start+1)throw new IOException("Registry changed during ranged transfer");
     Files.copy(chunk,out);
    }
   }
   return Files.newInputStream(archive,StandardOpenOption.READ,StandardOpenOption.DELETE_ON_CLOSE);
  } finally { Files.deleteIfExists(chunk);Files.deleteIfExists(archive); }
 }
 private static HttpResponse<Path> range(String code,Path chunk,long start,long end,String modified)
      throws IOException,InterruptedException{
  var request=HttpRequest.newBuilder(URI.create(BASE+code+".zip")).header("Range","bytes="+start+"-"+end)
   .header("Accept-Encoding","identity").timeout(Duration.ofSeconds(18)).GET();
  if(modified!=null)request.header("If-Range",modified);
  return CLIENT.send(request.build(),HttpResponse.BodyHandlers.ofFile(chunk,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING));
 }
 private static InputStream downloadOnce(String code) throws IOException,InterruptedException {
  // Fixed destinations, no redirects and no query strings.
  HttpResponse<Path> response;
  Path scratch=Files.createTempFile("mybiz-furs-",".zip");
  try {
   response=CLIENT.send(HttpRequest.newBuilder(URI.create(BASE+code+".zip"))
    .header("Accept","application/zip, application/octet-stream")
    .header("Cache-Control","no-cache").header("Accept-Encoding","identity").timeout(Duration.ofSeconds(75)).GET()
    .build(),HttpResponse.BodyHandlers.ofFile(scratch,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING));
   if(response.statusCode()!=200 || Files.size(scratch)>MAX_ARCHIVE) throw new IOException("Unexpected source response");
   return Files.newInputStream(scratch,StandardOpenOption.READ,StandardOpenOption.DELETE_ON_CLOSE);
  } finally { Files.deleteIfExists(scratch); }
 }
 static void refresh(Path target,InputStream companies,InputStream traders) throws IOException {
  refresh(target,companies,traders,null);
 }
 static boolean refresh(Path target,InputStream companies,InputStream traders,InputStream vat) throws IOException {
  var rows=new TreeMap<String,String>();
  var ambiguous=new HashSet<String>();
  var indicators=new HashMap<String,String>();
  var soleTraders=new HashSet<String>();
  int companyCount=load(companies,"PO",rows,ambiguous,indicators,soleTraders);
  int traderCount=load(traders,"DEJ",rows,ambiguous,indicators,soleTraders);
  if (companyCount==0 || traderCount==0 || rows.isEmpty()) throw new IOException("Empty registry");
  Map<String,String> traderStatuses=null;
  if(vat!=null) {
   try { traderStatuses=readTraderVat(vat,soleTraders); }
   catch(IOException ex) { System.err.println("FURS VAT indicators could not be read; retaining business lookup without VAT suggestions."); }
  }
  Path scratch=Files.createTempFile(target.getParent(),"furs-",".tsv");
  try {
   try(var writer=Files.newBufferedWriter(scratch,StandardCharsets.UTF_8)) {
    for(var item:rows.entrySet()) {
     var tax=item.getKey();
     writer.write(item.getValue());
     if(traderStatuses!=null){
      writer.write("\t");
      writer.write(soleTraders.contains(tax)?traderStatuses.getOrDefault(tax,"NOT_LISTED"):indicators.getOrDefault(tax,"UNKNOWN"));
     }
     writer.newLine();
    }
   }
   if(Files.size(scratch)>MAX_INDEX) throw new IOException("Oversized directory");
   Files.move(scratch,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
  } finally { Files.deleteIfExists(scratch); }
  return traderStatuses!=null;
 }
 private static Map<String,String> readTraderVat(InputStream archive,Set<String> soleTraders) throws IOException {
  var flags=new HashMap<String,String>();
  try(var zip=new ZipInputStream(new Limited(archive,MAX_ARCHIVE),StandardCharsets.UTF_8)){
   var entry=zip.getNextEntry();
   if(entry==null||entry.isDirectory()||!entry.getName().equalsIgnoreCase("DURS_zavezanci_FO.txt"))throw new IOException("Unexpected VAT registry ZIP");
   var reader=new BufferedReader(new InputStreamReader(new Limited(zip,MAX_MEMBER),StandardCharsets.UTF_8.newDecoder()));
   int valid=0,invalid=0;
   for(String line;(line=reader.readLine())!=null;){
    if(line.startsWith("\uFEFF"))line=line.substring(1);
    if(line.isBlank())continue;
    int[] chars=line.codePoints().toArray();
    if(chars.length<10){invalid++;continue;}
    var tax=field(chars,2,10);
    if(!TAX.matcher(tax).matches()){invalid++;continue;}
    valid++;
    // FO has a longer public personal record. Only examine the identifier and flag
    // and keep flags for tax numbers already present in the business-only DEJ list.
    if(soleTraders.contains(tax))flags.merge(tax,vatFlag(field(chars,0,2)),(x,y)->x.equals(y)?x:"UNKNOWN");
   }
   if(valid==0||invalid>Math.max(3,valid/100)||zip.getNextEntry()!=null)throw new IOException("Unexpected VAT registry content");
  }
  return flags;
 }
 private static String vatFlag(String flag){
  return switch(flag){
   case "" -> "IDENTIFIED";
   case "P", "O" -> "LIMITED";
   case "S", "Č" -> "GROUP";
   default -> "UNKNOWN";
  };
 }
 private static int load(InputStream archive,String code,Map<String,String> rows,Set<String> ambiguous,Map<String,String> indicators,Set<String> soleTraders) throws IOException {
  try(var zip=new ZipInputStream(new Limited(archive,MAX_ARCHIVE),StandardCharsets.UTF_8)) {
   var entry=zip.getNextEntry();
   if(entry==null || entry.isDirectory() || !entry.getName().equalsIgnoreCase("DURS_zavezanci_"+code+".txt")) throw new IOException("Unexpected registry ZIP");
   var reader=new BufferedReader(new InputStreamReader(new Limited(zip,MAX_MEMBER),
     StandardCharsets.UTF_8.newDecoder()));
   boolean company=code.equals("PO");
   int valid=0,invalid=0;
   for(String line;(line=reader.readLine())!=null;) {
    if(line.startsWith("\uFEFF")) line=line.substring(1);
    if(line.isBlank()) continue;
    String row=row(line,company);
    if(row==null) { invalid++; continue; }
    valid++;
    String key=row.substring(0,8);
    if(ambiguous.contains(key)) continue;
    String previous=rows.putIfAbsent(key,row);
    if(previous!=null && !previous.equals(row)) { rows.remove(key); ambiguous.add(key); }
    if(company){
     int[] chars=line.codePoints().toArray();
     String indicator=field(chars,2,4).equals("*")?vatFlag(field(chars,0,2)):"NOT_LISTED";
     indicators.merge(key,indicator,(x,y)->x.equals(y)?x:"UNKNOWN");
    } else soleTraders.add(key);
    if(rows.size()>500_000 || ambiguous.size()>100_000) throw new IOException("Oversized registry");
   }
   if(invalid>Math.max(3,valid/100) || zip.getNextEntry()!=null) throw new IOException("Unexpected registry content");
   return valid;
  }
 }
 static String row(String line,boolean company) {
  if(line.length()>600) return null;
  int[] c=line.codePoints().toArray();
  int taxStart=company?4:0, regStart=company?13:9, nameStart=company?42:27, addressStart=company?143:308;
  if(c.length<addressStart) return null;
  String tax=field(c,taxStart,taxStart+8), reg=field(c,regStart,regStart+10);
  String name=field(c,nameStart,addressStart),address=field(c,addressStart,addressStart+114);
  if(!TAX.matcher(tax).matches() || name.isBlank() || name.length()>255 ||
   !reg.matches("[0-9]{0,10}") || address.length()>255) return null;
  String postcode="",city="";
  var p=POSTAL.matcher(address);
  if(p.matches()) { address=p.group(1).strip(); postcode=p.group(2); city=p.group(3).strip(); }
  return String.join("\t",tax,reg,name,address,postcode,city);
 }
 private static String field(int[] src,int start,int end) {
  return new String(src,start,Math.min(end,src.length)-start).replaceAll("[\\p{Cc}\\p{Cf}]"," ").strip();
 }
 private static final class Limited extends FilterInputStream {
  private long remaining;
  Limited(InputStream source,long limit) { super(source); remaining=limit; }
  @Override public int read() throws IOException {
   int value=in.read();
   if(value!=-1 && remaining--<=0) throw new IOException("Oversized registry");
   return value;
  }
  @Override public int read(byte[] b,int off,int len) throws IOException {
   int count=in.read(b,off,(int)Math.min(len,Math.max(1,remaining+1)));
   if(count>0 && (remaining-=count)<0) throw new IOException("Oversized registry");
   return count;
  }
 }
}
