package bytesearch.cli;

import bytesearch.ToolInfo;
import bytesearch.core.load.UsageException;
import picocli.CommandLine;
import picocli.CommandLine.Command;

import java.io.PrintWriter;

@Command(name = "bytesearch", mixinStandardHelpOptions = true, versionProvider = Main.VersionProvider.class,
        description = "Static bytecode analysis for the JVM.",
        subcommands = {CheckLinkageCommand.class, IndexCommand.class, UpdateIndexCommand.class,
                IndexInfoCommand.class})
public final class Main implements Runnable {

    public static final int EXIT_OK = 0;
    public static final int EXIT_FINDINGS = 1;
    public static final int EXIT_ERROR = 2;

    public static void main(String[] args) {
        final PrintWriter out = new PrintWriter(System.out, true);
        final PrintWriter err = new PrintWriter(System.err, true);
        final int status = run(args, out, err);
        System.exit(status);
    }

    public static int run(String[] args, PrintWriter out, PrintWriter err) {
        final CommandLine commandLine = new CommandLine(new Main());
        commandLine.setOut(out);
        commandLine.setErr(err);
        commandLine.setCaseInsensitiveEnumValuesAllowed(true);
        commandLine.setExecutionExceptionHandler((exception, cmd, parseResult) -> {
            if (exception instanceof UsageException) {
                cmd.getErr().println("error: " + exception.getMessage());
            } else {
                cmd.getErr().println("internal error: " + exception);
                exception.printStackTrace(cmd.getErr());
            }
            return EXIT_ERROR;
        });
        commandLine.setExitCodeExceptionMapper(exception -> EXIT_ERROR);
        return commandLine.execute(args);
    }

    @Override
    public void run() {
        throw new CommandLine.ParameterException(new CommandLine(this), "Missing command");
    }

    static final class VersionProvider implements CommandLine.IVersionProvider {

        @Override
        public String[] getVersion() {
            return new String[] {"bytesearch " + ToolInfo.version()};
        }
    }
}
