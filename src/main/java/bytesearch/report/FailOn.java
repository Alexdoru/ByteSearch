package bytesearch.report;

public enum FailOn {
    ERROR,
    WARNING,
    NEVER;

    public boolean fails(Report report) {
        return switch (this) {
            case ERROR -> report.counts().errors() > 0;
            case WARNING -> report.counts().errors() + report.counts().warnings() > 0;
            case NEVER -> false;
        };
    }
}
