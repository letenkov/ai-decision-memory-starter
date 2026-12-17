package dm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TokenTest {
    @Test
    void parsing() {
        var tokens = Auth.parse("a:t1:analyst:analyst;o:t1:Руководитель закупок:owner");
        assertEquals("t1", tokens.get("a").tenant());
        assertEquals("Руководитель закупок", tokens.get("o").actor());
        assertEquals("owner", tokens.get("o").role());
        assertThrows(IllegalArgumentException.class, () -> Auth.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> Auth.parse("a:t1:x:admin"));
        var auth = new Auth("a:t1:analyst:analyst");
        assertNull(auth.resolve(null));
        assertNull(auth.resolve("Basic a"));
        assertNull(auth.resolve("Bearer unknown"));
        assertEquals("analyst", auth.resolve("Bearer a").actor());
    }
}
