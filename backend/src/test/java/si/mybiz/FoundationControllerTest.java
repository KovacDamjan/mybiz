package si.mybiz;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
class FoundationControllerTest {
 @Test void reportsApplication() { assertEquals("MyBiz", new FoundationController().status().get("application")); }
}
