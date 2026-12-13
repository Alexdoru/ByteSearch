package bytesearch.mixin;

import bytesearch.core.model.MemberInfo;
import bytesearch.report.FindingCode;

/**
 * One problem with a mixin in one world.
 *
 * @param mixinMember   the mixin member the problem is about; null for class-level problems
 * @param soft          the problem doesn't fail at runtime ({@code require = 0}, {@code @Pseudo}): a warning
 * @param key           identifies the same problem across the OLD and NEW worlds
 * @param runtimeError  what Mixin throws when applying; null for soft problems
 */
public record MixinProblem(FindingCode code, MemberInfo mixinMember, String targetMember, String message,
                           boolean soft, String key, String runtimeError) {
}
