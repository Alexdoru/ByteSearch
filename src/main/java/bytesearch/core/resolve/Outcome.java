package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MemberInfo;
import bytesearch.report.FindingCode;

/**
 * The evaluation of one reference in one world: resolution plus link-time checks.
 *
 * @param resolvedClass  the declaring class when resolution succeeded (also for link-check violations)
 * @param resolvedMember the resolved member when resolution succeeded
 */
public record Outcome(State state, FindingCode code, String runtimeError, String message, ClassInfo resolvedClass,
                      MemberInfo resolvedMember) {

    public static final Outcome OK = new Outcome(State.OK, null, null, null, null, null);

    public static Outcome resolved(ClassInfo declaring, MemberInfo member) {
        return new Outcome(State.OK, null, null, null, declaring, member);
    }

    public static Outcome broken(FindingCode code, String runtimeError, String message) {
        return new Outcome(State.BROKEN, code, runtimeError, message, null, null);
    }

    public static Outcome violation(FindingCode code, String runtimeError, String message, ClassInfo declaring,
                                    MemberInfo member) {
        return new Outcome(State.BROKEN, code, runtimeError, message, declaring, member);
    }

    public boolean ok() {
        return state == State.OK;
    }

    public Outcome withRuntimeErrorAndMessage(String newRuntimeError, String newMessage) {
        return new Outcome(state, code, newRuntimeError, newMessage, resolvedClass, resolvedMember);
    }

    public enum State {
        OK,
        BROKEN,
        UNKNOWN
    }
}
