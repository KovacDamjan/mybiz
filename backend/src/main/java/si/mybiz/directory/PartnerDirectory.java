package si.mybiz.directory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class PartnerDirectory {
 private final Path index;
 public PartnerDirectory(@Value("${mybiz.partner-directory.path:/app/partner-directory/index.tsv}") String path) {
  index = Path.of(path);
 }
 public record Match(String taxNumber,String registrationNumber,String name,String address,String postalCode,String city) {}
 public static Optional<String> normalize(String raw) {
  if (raw == null || raw.length() > 32) return Optional.empty();
  String normalized = raw.strip().toUpperCase(Locale.ROOT).replaceAll("[ -]", "");
  if (normalized.startsWith("SI")) normalized = normalized.substring(2);
  return normalized.matches("[1-9][0-9]{7}") ? Optional.of(normalized) : Optional.empty();
 }
 public Optional<Match> find(String taxNumber) throws IOException {
  Instant now=Instant.now(), refreshed=Files.getLastModifiedTime(index).toInstant();
  if (refreshed.isBefore(now.minus(Duration.ofDays(7))) || refreshed.isAfter(now.plusSeconds(60))
      || Files.size(index)>96L*1024*1024) throw new IOException("Directory unavailable");
  String prefix = taxNumber + "\t";
  try (var rows=Files.newBufferedReader(index)) {
   for (String line; (line=rows.readLine())!=null;) {
    if (!line.startsWith(prefix)) continue;
    String[] cols=line.split("\t",-1);
    if (cols.length!=6 || cols[2].isBlank()) throw new IOException("Invalid directory row");
    return Optional.of(new Match(cols[0],cols[1],cols[2],cols[3],cols[4],cols[5]));
   }
  }
  return Optional.empty();
 }
}
