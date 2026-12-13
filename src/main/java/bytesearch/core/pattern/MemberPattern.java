package bytesearch.core.pattern;

import java.util.regex.Pattern;

/**
 * The pattern syntax shared by search and the config file (SPEC §A7): {@code owner}, {@code owner#member} or
 * {@code owner#member(desc)}. The owner is an internal or dotted class name in which {@code *} matches within one
 * package segment and {@code **} across segments; {@code *} in the member or descriptor matches anything.
 * A pattern without a member matches the class itself and all of its members.
 */
public final class MemberPattern {

    private final String text;
    private final Pattern owner;
    private final Pattern member;
    private final Pattern desc;

    private MemberPattern(String text, Pattern owner, Pattern member, Pattern desc) {
        this.text = text;
        this.owner = owner;
        this.member = member;
        this.desc = desc;
    }

    /** @throws IllegalArgumentException if the pattern is malformed */
    public static MemberPattern parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("empty pattern");
        }
        final String trimmed = text.trim();
        final int hash = trimmed.indexOf('#');
        final String ownerPart = hash < 0 ? trimmed : trimmed.substring(0, hash);
        if (ownerPart.isEmpty()) {
            throw new IllegalArgumentException("pattern has no owner: " + text);
        }
        Pattern memberPattern = null;
        Pattern descPattern = null;
        if (hash >= 0) {
            final String rest = trimmed.substring(hash + 1);
            final int paren = rest.indexOf('(');
            final String memberPart = paren < 0 ? rest : rest.substring(0, paren);
            if (memberPart.isEmpty()) {
                throw new IllegalArgumentException("pattern has no member after '#': " + text);
            }
            memberPattern = glob(memberPart, false);
            if (paren >= 0) {
                descPattern = glob(rest.substring(paren), false);
            }
        }
        return new MemberPattern(trimmed, glob(ownerPart.replace('.', '/'), true), memberPattern, descPattern);
    }

    private static Pattern glob(String glob, boolean segments) {
        final StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            final char c = glob.charAt(i);
            if (c == '*') {
                if (segments && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    regex.append(".*");
                    i++;
                } else {
                    regex.append(segments ? "[^/]*" : ".*");
                }
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
    }

    /**
     * @param name null when matching a class
     * @param memberDesc null when matching a class
     */
    public boolean matches(String className, String name, String memberDesc) {
        if (!owner.matcher(className).matches()) {
            return false;
        }
        if (member == null) {
            return true;
        }
        if (name == null || !member.matcher(name).matches()) {
            return false;
        }
        return desc == null || memberDesc != null && desc.matcher(memberDesc).matches();
    }

    /** Matches a finding's target as written in reports: {@code owner} or {@code owner.name desc}. */
    public boolean matchesDisplay(String targetDisplay) {
        if (targetDisplay == null) {
            return false;
        }
        final int space = targetDisplay.indexOf(' ');
        final int dot = targetDisplay.indexOf('.');
        if (space < 0 || dot < 0 || dot > space) {
            return matches(targetDisplay, null, null);
        }
        return matches(targetDisplay.substring(0, dot), targetDisplay.substring(dot + 1, space),
                targetDisplay.substring(space + 1));
    }

    @Override
    public String toString() {
        return text;
    }
}
