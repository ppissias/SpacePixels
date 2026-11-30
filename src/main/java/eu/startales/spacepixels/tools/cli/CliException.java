package eu.startales.spacepixels.tools.cli;

/** A command that cannot go on, with the exit code that says why (the codes are the same for every command). */
public final class CliException extends RuntimeException {
    /** Every requested step succeeded. */
    public static final int OK = 0;
    /** Something unexpected went wrong; the message says what. */
    public static final int INTERNAL = 1;
    /** A wrong command, option or name. */
    public static final int INVALID_INPUT = 2;
    /** A choice or setting is needed (the message names the option), or a step this one depends on is missing. */
    public static final int NEEDS_OPTION = 3;
    /** An external service or tool failed (plate solver, catalogue, predictions, Siril). */
    public static final int EXTERNAL = 4;
    /** Some sessions succeeded and others failed or were skipped with a problem; the output lists each. */
    public static final int PARTIAL = 5;

    private final int exitCode;

    /** A failure with its exit code. */
    public CliException(int exitCode, String message) {
        super(message);
        this.exitCode = exitCode;
    }

    /** The process exit code. */
    public int exitCode() { return exitCode; }
}
