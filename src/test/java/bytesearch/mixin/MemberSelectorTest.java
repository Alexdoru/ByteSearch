package bytesearch.mixin;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemberSelectorTest {

    private static boolean matches(String selector, String owner, String name, String desc) {
        return MemberSelector.parse(selector).matches(owner, name, desc);
    }

    @Test
    void nameAndDescriptorForms() {
        assertTrue(matches("tick", "a/B", "tick", "()V"));
        assertTrue(matches("tick", "a/B", "tick", "(I)V"));
        assertTrue(matches("tick()V", "a/B", "tick", "()V"));
        assertFalse(matches("tick()V", "a/B", "tick", "(I)V"));
        assertTrue(matches("energy:I", "a/B", "energy", "I"));
        assertTrue(matches("<init>", "a/B", "<init>", "(I)V"));
        assertTrue(matches("<clinit>()V", "a/B", "<clinit>", "()V"));
    }

    @Test
    void ownerForms() {
        assertTrue(matches("La/B;tick()V", "a/B", "tick", "()V"));
        assertFalse(matches("La/B;tick()V", "a/C", "tick", "()V"));
        assertTrue(matches("a.B.tick()V", "a/B", "tick", "()V"));
        final MemberSelector selector = MemberSelector.parse("La/B;tick()V");
        assertEquals("a/B", selector.getOwner());
    }

    @Test
    void wildcardsAndQuantifiers() {
        assertTrue(matches("*", "a/B", "anything", "()V"));
        assertTrue(matches("tick*", "a/B", "tick", "(J)V"));
        assertFalse(matches("tick*", "a/B", "ticker", "()V"));
        assertTrue(matches("tick+", "a/B", "tick", "()V"));
        assertTrue(matches("tick{1,2}", "a/B", "tick", "()V"));
    }

    @Test
    void regexForms() {
        assertTrue(matches("/^ti.k$/", "a/B", "tick", "()V"));
        assertFalse(matches("/^ti.k$/", "a/B", "tock", "()V"));
        assertTrue(matches("name=/^on/ desc=/\\(I\\)V/", "a/B", "onTick", "(I)V"));
        assertFalse(matches("name=/^on/ desc=/\\(I\\)V/", "a/B", "onTick", "()V"));
    }

    @Test
    void whitespaceIsIgnoredExceptInRegexForms() {
        final MemberSelector field = MemberSelector.parse("a/B.energy : I");
        assertEquals("a/B", field.getOwner());
        assertEquals("energy", field.getName());
        assertEquals("I", field.getDesc());
        final MemberSelector method = MemberSelector.parse("La/B;heal (F)V");
        assertEquals("a/B", method.getOwner());
        assertEquals("heal", method.getName());
        assertEquals("(F)V", method.getDesc());
        assertTrue(matches("name=/^on Tick$/", "a/B", "on Tick", "()V"));
        assertFalse(matches("name=/^on Tick$/", "a/B", "onTick", "()V"));
    }

    @Test
    void invalidSelectorsAreRejected() {
        for (final String invalid : new String[] {"", "tick(Lbroken", "tick(I)", "/[/", "tick:Q"}) {
            assertThrows(IllegalArgumentException.class, () -> MemberSelector.parse(invalid), invalid);
        }
    }
}
