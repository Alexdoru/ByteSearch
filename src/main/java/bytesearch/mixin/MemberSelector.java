package bytesearch.mixin;

import org.objectweb.asm.Type;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A Mixin target selector (SPEC §A4.5): {@code name}, {@code name(desc)ret}, {@code name:fieldDesc},
 * {@code Lowner;name(desc)ret}, {@code owner.name(desc)ret}, {@code <init>}, {@code <clinit>}, {@code *}, a
 * quantifier suffix ({@code name*}, {@code name+}, {@code name{n}}) and the regex forms {@code /regex/} and
 * {@code name=/regex/ desc=/regex/ owner=/regex/}.
 * As in Mixin, {@code name*} is a quantifier ("every overload of name"), not a prefix wildcard.
 */
public final class MemberSelector {

    private static final Pattern REGEX_PART = Pattern.compile("(owner|name|desc)=/(.*?)/");
    private static final Pattern QUANTIFIER = Pattern.compile("(\\*|\\+|\\{[0-9,]*\\})$");

    private final String text;
    private final String owner;
    private final String name;
    private final String desc;
    private final Pattern ownerRegex;
    private final Pattern nameRegex;
    private final Pattern descRegex;

    private MemberSelector(String text, String owner, String name, String desc, Pattern ownerRegex, Pattern nameRegex,
                           Pattern descRegex) {
        this.text = text;
        this.owner = owner;
        this.name = name;
        this.desc = desc;
        this.ownerRegex = ownerRegex;
        this.nameRegex = nameRegex;
        this.descRegex = descRegex;
    }

    /** @throws IllegalArgumentException if the selector can't be parsed */
    public static MemberSelector parse(String selector) {
        final String s = selector == null ? "" : selector.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("empty selector");
        }
        if (s.startsWith("/") || REGEX_PART.matcher(s).find()) {
            return parseRegex(s);
        }
        if (s.equals("*")) {
            return new MemberSelector(s, null, null, null, null, null, null);
        }
        String rest = s;
        String owner = null;
        final int paren = rest.indexOf('(');
        final int colon = rest.indexOf(':');
        final int memberEnd = paren >= 0 ? paren : colon >= 0 ? colon : rest.length();
        if (rest.startsWith("L") && rest.indexOf(';') > 0 && rest.indexOf(';') < memberEnd) {
            owner = rest.substring(1, rest.indexOf(';'));
            rest = rest.substring(rest.indexOf(';') + 1);
        } else {
            final int lastDot = rest.substring(0, memberEnd).lastIndexOf('.');
            if (lastDot > 0) {
                owner = rest.substring(0, lastDot).replace('.', '/');
                rest = rest.substring(lastDot + 1);
            }
        }
        final int descStart = indexOfAny(rest, '(', ':');
        String name = descStart < 0 ? rest : rest.substring(0, descStart);
        String desc = null;
        if (descStart >= 0) {
            desc = rest.charAt(descStart) == ':' ? rest.substring(descStart + 1) : rest.substring(descStart);
            validateDescriptor(desc, rest.charAt(descStart) == '(');
        }
        final Matcher quantifier = QUANTIFIER.matcher(name);
        if (quantifier.find()) {
            name = name.substring(0, quantifier.start());
        }
        if (name.isEmpty() && desc == null) {
            throw new IllegalArgumentException("selector has no name: " + selector);
        }
        if (!name.isEmpty() && !isValidName(name)) {
            throw new IllegalArgumentException("invalid member name in selector: " + selector);
        }
        return new MemberSelector(s, owner, name.isEmpty() ? null : name, desc, null, null, null);
    }

    private static MemberSelector parseRegex(String s) {
        try {
            if (s.startsWith("/") && s.endsWith("/") && s.length() >= 2 && !REGEX_PART.matcher(s).find()) {
                return new MemberSelector(s, null, null, null, null, Pattern.compile(s.substring(1, s.length() - 1)),
                        null);
            }
            Pattern ownerRegex = null;
            Pattern nameRegex = null;
            Pattern descRegex = null;
            final Matcher matcher = REGEX_PART.matcher(s);
            while (matcher.find()) {
                final Pattern pattern = Pattern.compile(matcher.group(2));
                switch (matcher.group(1)) {
                    case "owner" -> ownerRegex = pattern;
                    case "name" -> nameRegex = pattern;
                    default -> descRegex = pattern;
                }
            }
            if (ownerRegex == null && nameRegex == null && descRegex == null) {
                throw new IllegalArgumentException("unparseable regex selector: " + s);
            }
            return new MemberSelector(s, null, null, null, ownerRegex, nameRegex, descRegex);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("invalid regex in selector " + s + ": " + e.getDescription());
        }
    }

    private static void validateDescriptor(String desc, boolean method) {
        try {
            if (method) {
                Type.getMethodType(desc).getArgumentTypes();
                if (desc.endsWith(")")) {
                    throw new IllegalArgumentException("method descriptor without return type: " + desc);
                }
            } else if (Type.getType(desc).getSort() == Type.METHOD) {
                throw new IllegalArgumentException("not a field descriptor: " + desc);
            }
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid descriptor " + desc, e);
        }
    }

    private static boolean isValidName(String name) {
        if (name.equals("<init>") || name.equals("<clinit>")) {
            return true;
        }
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (c == '.' || c == ';' || c == '[' || c == '/' || c == '<' || c == '>' || Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOfAny(String s, char a, char b) {
        final int ia = s.indexOf(a);
        final int ib = s.indexOf(b);
        if (ia < 0) {
            return ib;
        }
        return ib < 0 ? ia : Math.min(ia, ib);
    }

    /** @param memberOwner the class declaring or referencing the member */
    public boolean matches(String memberOwner, String memberName, String memberDesc) {
        if (owner != null && !owner.equals(memberOwner)) {
            return false;
        }
        if (ownerRegex != null && !ownerRegex.matcher(memberOwner).find()) {
            return false;
        }
        if (name != null && !name.equals(memberName)) {
            return false;
        }
        if (nameRegex != null && !nameRegex.matcher(memberName).find()) {
            return false;
        }
        if (desc != null && !desc.equals(memberDesc)) {
            return false;
        }
        return descRegex == null || descRegex.matcher(memberDesc).find();
    }

    /** Whether owner, name and descriptor are all given literally, so the selector names exactly one member. */
    public boolean isFullyQualified() {
        return owner != null && name != null && desc != null;
    }

    @Override
    public String toString() {
        return text;
    }

    public String getOwner() {
        return owner;
    }

    public String getName() {
        return name;
    }

    public String getDesc() {
        return desc;
    }
}
