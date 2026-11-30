package eu.startales.spacepixels.tools.cli;

/** The command line's usage text, as CLI.md gives it. */
final class Help {
    /** Not instantiated. */
    private Help() { }

    /** The text for one command, or the overview when {@code command} is null or unknown. */
    static String text(String command) {
        if (command != null) switch (command) {
            case "init": return """
                    init <folder> [--site <IAU code>] [--latitude <deg>] [--longitude <deg>] [--altitude <m>]
                                  [--profile <detection profile .json>] [--min-frames <n>]
                      Makes <folder> a workspace: each subfolder with images is one session of calibrated frames, with
                      its data-quality masks, if any, in a dq_masks folder inside it. Saves spacepixels_workspace.json
                      there with the site (from your SpacePixels settings unless given), the profile (your saved
                      profile unless given) and the smallest session to detect on (6 frames unless given), then lists
                      the sessions as 'inventory' does. Running it again changes only the settings given.""";
            case "inventory": return """
                    inventory [--workspace <folder>]
                      Lists every session: its frames (time span, exposure, filter, detector, field centre), masks,
                      preparation, plate solution, catalogue, plate correction, known-object predictions (depth, date),
                      excluded areas (drawn and derived), detection reports, and the next step it needs.""";
            case "prepare": return """
                    prepare [<session>...] [--siril <siril-cli>] [--workspace <folder>]
                      Converts each session's frames to 16 bits when needed and aligns them with Siril, as the window's
                      import with 'Align with Siril' does; no calibration. Monochrome frames only. Sessions already
                      prepared are left as they are. All sessions when none is named.""";
            case "solve": return """
                    solve [<session>...] [--solver astrometry-net|local|astap] [--workspace <folder>]
                      Plate solves one prepared frame, fetches the Gaia catalogue, fits the plate correction and fetches
                      the known asteroids and comets for the workspace's site, to the depth the frames reach. Steps
                      already done are skipped; predictions shallower than the frames are fetched again.""";
            case "detect": return """
                    detect [<session>...] [--search point|trailed|both] [--auto-tune low|medium|high|maximum|off]
                           [--report] [--workspace <folder>]
                      Applies the data-quality masks, then detects with the workspace's profile: the point faint-mover
                      search, the short-trail one, or both (default), auto-tuned (default maximum). If Auto-Tune cannot
                      tune, the profile is used as given and the output says so. Writes report data only unless
                      --report. Sessions with fewer frames than the workspace's minimum are skipped.""";
            default: break;
        }
        return """
                SpacePixels command line: batch asteroid searches over a workspace of sessions.
                Every command prints one JSON document; progress goes to the error stream. Exit codes: 0 done,
                1 internal error, 2 invalid input, 3 a setting or an earlier step is needed, 4 an external service
                or tool failed, 5 some sessions failed.

                  init <folder>      make a folder a workspace and list its sessions
                  inventory          list the sessions and what each needs next
                  prepare            convert and align the sessions with Siril
                  solve              plate solve, catalogue, plate correction, known-object predictions
                  detect             apply data-quality masks and detect
                  help <command>     the options of a command

                The commands after init find the workspace in the current folder or one above it, or use --workspace.""";
    }
}
