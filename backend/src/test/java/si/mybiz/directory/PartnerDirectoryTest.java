package si.mybiz.directory;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PartnerDirectoryTest {
 @TempDir Path temp;
 private static String company(String tax,String name,String address){
  return "%-4s%s %-10s %-10s %-6s %-101s%-114s08".formatted(" ",tax,"1234567000","","",name,address);
 }
 private static String trader(String tax,String name,String address){
  return "%s %-10s %-6s %-281s%-114s08".formatted(tax,"7654321000","",name,address);
 }
 private static InputStream zip(String code,String... rows) throws Exception {
  var bytes=new ByteArrayOutputStream();
  try(var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)){
   zip.putNextEntry(new ZipEntry("DURS_zavezanci_"+code+".txt"));
   zip.write((String.join("\r\n",rows)+"\r\n").getBytes(StandardCharsets.UTF_8));
   zip.closeEntry();
  }
  return new ByteArrayInputStream(bytes.toByteArray());
 }
 @Test void parsesBothOfficialShapesAndKeepsUnicodeAndAddressParts() throws Exception {
  Path file=temp.resolve("index.tsv");
  FursDirectorySync.refresh(file,zip("PO","\uFEFF"+company("12345679","Vzorčni d.o.o.","Črešnje 12, 3320 Velenje")),
   zip("DEJ",trader("12345687","Primer Žužek s.p.","Žitna cesta 4 1000 Ljubljana")));
  var db=new PartnerDirectory(file.toString());
  var first=db.find(PartnerDirectory.normalize(" si 1234-5679 ").orElseThrow()).orElseThrow();
  assertEquals(new PartnerDirectory.Match("12345679","1234567000","Vzorčni d.o.o.","Črešnje 12","3320","Velenje"),first);
  var second=db.find("12345687").orElseThrow();
  assertEquals("Primer Žužek s.p.",second.name());
  assertEquals("Ljubljana",second.city());
  assertTrue(db.find("12345678").isEmpty());
 }
 @Test void carriesOnlyRecognizedPublicVatFlagsForActiveBusinessRecords() throws Exception {
  Path file=temp.resolve("index.tsv");
  assertTrue(FursDirectorySync.refresh(file,zip("PO",company("12345679","Vzorčni d.o.o.","")),
    zip("DEJ",trader("12345687","Primer Žužek s.p.",""),trader("12345695","Vzorec s.p.",""),
      trader("12345709","Primer brez identifikacije s.p.","")),
    zip("FO","  12345687Full name and private address not used","P 12345695Do not retain this content","  99999999No business row")));
  var db=new PartnerDirectory(file.toString());
  assertEquals(PartnerDirectory.VatStatus.IDENTIFIED,db.vat("SI12345687").status());
  assertEquals(PartnerDirectory.VatStatus.LIMITED,db.vat("12345695").status());
  assertEquals(PartnerDirectory.VatStatus.NOT_LISTED,db.vat("12345709").status());
  assertEquals(PartnerDirectory.VatStatus.NOT_FOUND,db.vat("99999999").status());
  assertFalse(Files.readString(file).contains("private address"));
  assertEquals("Primer Žužek s.p.",db.find("12345687").orElseThrow().name());
 }
 @Test void malformedVatSourceDoesNotDropPartnerLookupOrInventNonRegistration() throws Exception {
  Path file=temp.resolve("index.tsv");
  assertFalse(FursDirectorySync.refresh(file,zip("PO",company("12345679","Vzorčni d.o.o.","")),
   zip("DEJ",trader("12345687","Primer Žužek s.p.","")),zip("FO","bad source")));
  var db=new PartnerDirectory(file.toString());
  assertTrue(db.find("12345687").isPresent());
  assertEquals(PartnerDirectory.VatStatus.UNAVAILABLE,db.vat("12345687").status());
 }
 @Test void leavesAmbiguousAddressUnsplitAndNeverChoosesConflictingRows() throws Exception {
  Path file=temp.resolve("index.tsv");
  FursDirectorySync.refresh(file,zip("PO",company("12345679","Vzorčni d.o.o.","Brez razpoznavne pošte"),
     company("12345687","Podjetje A","")),
    zip("DEJ",trader("12345687","Nepovezano B s.p.","")));
  var db=new PartnerDirectory(file.toString());
  var first=db.find("12345679").orElseThrow();
  assertEquals("",first.postalCode());
  assertEquals("Brez razpoznavne pošte",first.address());
  assertTrue(db.find("12345687").isEmpty());
 }
 @Test void badRefreshPreservesLastGoodAndExpiredIsNotMistakenForNoMatch() throws Exception {
  Path file=temp.resolve("index.tsv");
  Files.writeString(file,"existing");
  assertThrows(IOException.class,()->FursDirectorySync.refresh(file,zip("PO","wrong"),zip("DEJ","wrong")));
  assertEquals("existing",Files.readString(file));
  Files.setLastModifiedTime(file,FileTime.from(Instant.now().minus(8,ChronoUnit.DAYS)));
  assertThrows(IOException.class,()->new PartnerDirectory(file.toString()).find("12345679"));
  assertTrue(PartnerDirectory.normalize("AT12345679").isEmpty());
  assertTrue(PartnerDirectory.normalize("1234567").isEmpty());
 }
}
