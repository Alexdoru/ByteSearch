package bytesearch.core.world;

import java.util.Set;

/**
 * Records whether an evaluation looked up any class name defined by the target (old or new). An evaluation that
 * didn't is identical in the OLD and NEW worlds, because they differ only in those classes.
 */
public final class Trace {

    private final Set<String> targetNames;
    private boolean touched;

    public Trace(Set<String> targetNames) {
        this.targetNames = targetNames;
    }

    public void visit(String className) {
        if (!touched && targetNames.contains(className)) {
            touched = true;
        }
    }

    public void markTouched() {
        touched = true;
    }

    public Trace child() {
        return new Trace(targetNames);
    }

    public boolean touched() {
        return touched;
    }
}
