package bytesearch.analysis;

/** An analysis over the worlds of one run. New analyses implement this and are registered by the command. */
public interface Analysis {

    AnalysisResult run(AnalysisContext context);
}
