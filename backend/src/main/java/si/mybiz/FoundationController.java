package si.mybiz;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
@RestController
public class FoundationController {
 @GetMapping("/api/v1/status")
 public Map<String,String> status() { return Map.of("application","MyBiz","stage","foundation"); }
}
