package bytesearch.core.pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemberPatternTest {

    @Test
    void ownerGlobs() {
        assertTrue(MemberPattern.parse("com/example/Foo").matches("com/example/Foo", null, null));
        assertTrue(MemberPattern.parse("com.example.Foo").matches("com/example/Foo", null, null));
        assertTrue(MemberPattern.parse("com/example/*").matches("com/example/Foo", null, null));
        assertFalse(MemberPattern.parse("com/example/*").matches("com/example/sub/Foo", null, null));
        assertTrue(MemberPattern.parse("com.example.**").matches("com/example/sub/Foo", null, null));
    }

    @Test
    void members() {
        final MemberPattern getters = MemberPattern.parse("com/example/util/Helpers#get*");
        assertTrue(getters.matches("com/example/util/Helpers", "getValue", "()I"));
        assertFalse(getters.matches("com/example/util/Helpers", "setValue", "(I)V"));
        assertFalse(getters.matches("com/example/util/Helpers", null, null));
        final MemberPattern exact = MemberPattern.parse("a/B#m(I)V");
        assertTrue(exact.matches("a/B", "m", "(I)V"));
        assertFalse(exact.matches("a/B", "m", "(J)V"));
        assertTrue(MemberPattern.parse("a/B").matches("a/B", "m", "(I)V"));
    }

    @Test
    void reportTargets() {
        assertTrue(MemberPattern.parse("a/B#m").matchesDisplay("a/B.m (I)V"));
        assertTrue(MemberPattern.parse("a/*").matchesDisplay("a/B"));
        assertFalse(MemberPattern.parse("a/B#m").matchesDisplay("a/B"));
    }

    @Test
    void malformed() {
        assertThrows(IllegalArgumentException.class, () -> MemberPattern.parse(""));
        assertThrows(IllegalArgumentException.class, () -> MemberPattern.parse("#m"));
        assertThrows(IllegalArgumentException.class, () -> MemberPattern.parse("a/B#"));
    }
}
