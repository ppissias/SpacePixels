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
                      Makes <folder> a workspace: when <folder> holds images directly it becomes a single-session
                      workspace; otherwise each subfolder with images is one session of calibrated frames, with its
                      data-quality masks, if any, in a dq_masks folder inside it. Saves spacepixels_workspace.json
                      there with the site (from your SpacePixels settings unless given), the profile (your saved
                      profile unless given) and the smallest session to detect on (6 frames unless given), then lists
                      the sessions as 'inventory' does. Running it again changes only the settings given. When an IAU
                      code is given without coordinates, the code's own place is looked up from JPL Horizons (or a
                      saved site with that code when offline); your own site's coordinates are never copied to
                      another code, and your SpacePixels settings are not changed.""";
            case "inventory": return """
                    inventory [--workspace <folder>]
                      Lists every session: its frames (time span, exposure, filter, detector, field centre), masks,
                      preparation, plate solution, catalogue, plate correction, known-object predictions (depth, date),
                      excluded areas (drawn and derived), excluded frames, detection reports, and the next step it needs.""";
            case "prepare": return """
                    prepare [<session>...] [--siril <siril-cli>] [--align siril|spacepixels] [--negative-values offset|clip]
                            [--outliers stop|clip|preserve] [--keep-intermediates] [--workspace <folder>]
                      Converts supported inputs (XISF, compressed FITS, 32-bit FITS, signed/scaled 16-bit and RGB
                      colour FITS) to unsigned 16-bit monochrome FITS and aligns each session that needs it, writing the
                      final aligned frames and preparation.json into prepared_<timestamp> directly inside the session
                      folder. Intermediate conversion and Siril working folders are removed once complete unless
                      --keep-intermediates is given. No calibration is performed; raw Bayer colour frames are refused.
                      --align: siril (the default when Siril is available; fails without it) or spacepixels (aligns
                      the frames on their stars without Siril; the default when Siril is not available).
                      --negative-values (default offset) and --outliers (default stop) control pixel scaling during
                      conversion. Sessions already prepared are left as they are. All sessions when none is named.""";
            case "solve": return """
                    solve [<session>...] [--solver <solver,solver,...>] [--gaia dr3|dr4] [--workspace <folder>]
                      Plate solves one prepared frame, fetches the Gaia catalogue, fits the plate correction and fetches
                      the known asteroids and comets for the workspace's site, to the depth the frames reach. Steps
                      already done are skipped; predictions shallower than the frames are fetched again.
                      --solver: astrometry-net (the online service, the default), local (a local server with the
                      Astrometry.net API) or astap, or several comma-separated, tried in that order until one solves
                      the frame, for example --solver astap,astrometry-net.
                      --gaia: dr3 (default, epoch J2016.0; required for MPC ADES export) or dr4 (opt-in, epoch J2017.5).
                      Switching a session's Gaia release fetches the requested release and refits its plate correction;
                      if all providers for the requested release fail, any previous usable catalogue is kept.""";
            case "detect": return """
                    detect [<session>...] [--folder <dir>] [--profile <file>] [--search off|point|trailed|both]
                           [--auto-tune low|medium|high|maximum|off] [--report html|data|none] [--html] [--data-only]
                           [--again] [--on-quality-warning warn|stop] [--on-mask-error warn|stop]
                           [--on-auto-tune-error stop|use-profile] [--input-preparation convert|strict]
                           [--negative-values offset|clip] [--outliers stop|clip|preserve] [--gpu auto|gpu|cpu]
                           [--gpu-device <id>] [--max-category-items <n>] [--visualization <file>]
                           [--site <IAU code>] [--latitude <deg>] [--longitude <deg>] [--altitude <m>]
                           [--workspace <folder>]
                      Detects through the shared detection operation (conversion, data-quality masks, quality check,
                      Auto-Tune, detection, report). With --folder <dir>, runs directly on one already-aligned folder
                      without a workspace (using --profile, else your saved profile, else built-in defaults). Without
                      --folder, runs in place on the workspace's prepared unsigned 16-bit monochrome sessions (run
                      'prepare' first if not already prepared; skips sessions below the frame minimum, and reuses an
                      up-to-date report unless --again).
                      Defaults: --auto-tune maximum, --on-auto-tune-error stop, --on-quality-warning warn,
                      --on-mask-error warn, --report html (--data-only is --report data), --search follows the profile
                      (point for a new profile; both runs point then trailed in one pass).
                      With --folder <dir> only: --input-preparation convert (converts XISF, compressed .fz, 32-bit and
                      colour FITS to 16-bit monochrome; strict refuses non-mono16 input), --negative-values offset,
                      --outliers stop. For workspace sessions, pass conversion options to 'prepare' instead.
                      Saved sidecars in the detected folder (sky catalogue, plate correction, known asteroids/comets
                      and excluded areas) are used automatically.""";
            case "objects": return """
                    objects [<session>...] [--report <detections folder>] [--ids <id,id,...>] [--measure-faint-movers]
                            [--workspace <folder>]
                      Lists the objects of each session's latest point and short-trail reports (or the report named):
                      kind, known-object status and names, rate and direction, score, artefact flags (satellite-trail
                      line, stationary, edge), the weak-signal note and observations reduced against the Gaia-checked plate solution. Tracks
                      are measured frame by frame; faint movers are measured in sub-stacks with --measure-faint-movers
                      (this reads the frames, so name the ones you need with --ids) and the measurement is saved
                      beside the report, as the Asteroids & Comets window saves it, unless sub-stacks are saved.""";
            case "identify": return """
                    identify [<session>...] [--report <detections or recovery folder>] [--object <name>] [--again] [--workspace <folder>]
                      Identify all, as in the Asteroids & Comets window: asks JPL and SkyBoT, without a magnitude limit,
                      for every known object near the objects that are not Known, compares every object with the
                      predictions with those added, and marks Possible an object with a known one within 1' whose motion
                      agrees. Saves the changes beside the report (objects, link and export read them) and adds the
                      objects found to the session's predictions. Run it again later: newly designated objects are found.
                      Each run is recorded beside the report, so export can tell an object that was never checked.
                      With --report recovery_<time> (a night kept in the Follow-up planner), checks the known objects
                      within 1' of the find instead, and the MPC Isolated Tracklet File for its night, as its Search a
                      session tab does, for the export.
                      With --object <name> (a linked object in objects/<name>.object.json), checks the known objects
                      within 1' (no magnitude limit) of each confirmed recovered visit, and the MPC Isolated Tracklet
                      File for its night, and records the results in the object file for export, skipping visits that
                      already have a completed clean check unless --again is given. A visit measured at a single place
                      is compared with the motion of the object's orbit there. The tracklet file is downloaded when
                      SpacePixels has no copy.""";
            case "offsets": return """
                    offsets [<session>...] [--report <detections folder>] [--sub-stacks] [--workspace <folder>]
                      How far the positions SpacePixels measures for known asteroids lie from JPL Horizons (O - C): for
                      every Known object of the sessions' latest reports (or the report named) with a Horizons orbit in
                      the saved predictions, each reported position's offset in RA*cos(Dec) and Dec, in arcseconds, and
                      the mean, RMS and outliers per session and over all sessions named, single frames and sub-stacks
                      apart. Objects whose Horizons 3-sigma uncertainty exceeds 1" are listed but not summarized.
                      --sub-stacks also measures each known track, and a known faint mover without saved sub-stacks,
                      in 3 sub-stacks along its motion (this reads the frames, one at a time). Writes nothing.""";
            case "itf": return """
                    itf [<session>...] [--report <detections or recovery folder>] [--object <name>] [--again] [--refresh]
                        [--workspace <folder>]
                      Looks up every object of the sessions' reports in the MPC Isolated Tracklet File, in one scan:
                      tracklets of the same night and of nights up to 15 days away, with offset, rate and direction
                      differences. Uses SpacePixels' cached copy, downloading it when missing or with --refresh.
                      The check is recorded beside each report, as identify is.
                      With --report recovery_<time> or --object <name>, looks up the recovered night or the linked
                      object's confirmed recovered visits instead, as identify does with its known-object check, and
                      records the results there; --object skips visits already checked unless --again or --refresh.
                      A tracklet of the same night that matches keeps the visit out of 'export'.""";
            case "link": return """
                    link [<session>...] [--max-days <d>] [--max-rms <arcsec>] [--control <session>] [--all-pairs]
                         [--workspace <folder>]
                      Follows the objects of the sessions' latest reports across nights, all against all: each object's
                      one-night orbit is predicted to the other sessions' objects; pairs within 0.5' + 0.35' per day
                      (a straight line for objects slower than 15"/h), with similar rate (6"/h or 35 %) and direction
                      (25 degrees from 2"/h), none slower than 1"/h, nights at most --max-days apart (10), are fitted
                      together, and a joint RMS within
                      --max-rms (0.35") accepts the mutually best ones. Lists the links, the consistent groups they form
                      (at most one candidate per report/session, checked jointly across 3+ nights), and any ambiguous or
                      conflicting components with their pairwise links.
                      --control moves that session's objects to the opposite side of its field and counts the links
                      chance gives. Faint movers use their fitted path unless all their saved sub-stacks are clear.""";
            case "orbit": return """
                    orbit [<session/report#id>...] [--object <name>] [--at <time,time,...>] [--workspace <folder>]
                      Fits one orbit (built-in solver) to the named objects together (each observation at its own site)
                      and predicts it at the given UTC times (ISO 8601) for the workspace's site (or geocentrically when
                      the workspace has no site coordinates), reporting forecastSite and the uncertainty ellipse. --object
                      adds a linked object's detections and its measured places on other nights (see 'object'), each
                      weighted by its uncertainty, and lists how far each place lies from the orbit.""";
            case "object": return """
                    object <name> [<session/report#id>...] [--board <name> --panel <id>] [--measure <session>@<ra>,<dec>]...
                           [--link-reports] [--clear] [--workspace <folder>]
                      A linked object kept as objects/<name>.object.json in the workspace: the detections that make it
                      (at most one detection per report) and its measured places on nights without a detection, which
                      orbit, coverage, recover and board take with --object. Adds the detections named; with a board panel,
                      the panel's objects, the places the user clicked in its cut-outs and, in the other sessions where
                      the path search found the object, the place found, measured with the centroid a click uses (on the
                      stack along the orbit when there is one), recording visit-level recovery evidence. A place clicked
                      on a panel marked Real for a session the search did not search, with a clear centroid at
                      signal-to-noise 5 or more, counts as found. Places and visits taken from that panel before are
                      replaced; a possible find is taken only when clicked. With --measure (repeatable), measures the
                      source at the given ICRS position (degrees) in the session's middle frame with the same windowed
                      centroid, requiring a clear centroid at signal-to-noise 5 or more within two star widths, and
                      records it as a found recovery visit (no board or orbit prediction is used), replacing places and
                      visits measured at a coordinate in that session. --link-reports writes symmetric multi-night links
                      (linked_nights.json) beside each detection report so the Asteroids & Comets window shows the same
                      links. --clear empties the object first. Lists the object.""";
            case "coverage": return """
                    coverage [<session/report#id>...] [--object <name>] [--sessions <name,name,...>] [--workspace <folder>]
                      Fits one orbit to the named objects and says which frames of the sessions (all unless named)
                      it falls in, with the pixel positions at the first and last of them, and whether the default
                      targeted search can run there: searchable (default search plan succeeds), lookable (beyond 3′
                      but its circle fits in a cut-out), too uncertain, or not searchable (e.g. fewer than 3 usable
                      frames, unavailable uncertainty ensemble, or too many motions), with the planner's refusal.""";
            case "recover": return """
                    recover [<session/report#id>...] [--object <name>] --session <name> [--radius <arcsec> | --whole-ellipse]
                            [--save] [--workspace <folder>]
                      Looks for the named objects along their joint orbit in a session where they were not detected:
                      the frames' star-free residuals are added along the predicted path at every offset within the
                      prediction's 3σ uncertainty ellipse + 3" (up to 3′; beyond, it is not searched), following
                      several motions when the possible orbits drift apart over the session (at most 20); --radius
                      searches a circle instead, at any uncertainty; --whole-ellipse searches the ellipse beyond 3′,
                      where it lies on the frames (less sensitive: more places tried). The same search runs at up to four control places
                      beside the searched region. Gives the signal-to-noise, the controls', the offset and the position
                      found; found at 5 or more and 2 above every control, possible at 4 and 1 above (when no control
                      fits beside the region, the best other peak in it stands in; at most possible without either). Where found, measures it in up to 3 sub-stacks along the motion followed. With --save (needs --object),
                      a clearly found recovery is saved into objects/<name>.object.json as a found recovery visit and its
                      measured places, replacing places and visits saved by recover for that session before; anything
                      less than found fails without saving.""";
            case "stamps": return """
                    stamps [<session>...] --ids <id,id,...> [--report <detections folder>] [--size <pixels>]
                           [--workspace <folder>]
                      Writes a PNG per object into the session's stamps folder: cut-outs (64 px unless --size) from the
                      first, middle and last frames of its path and the mean of all its frames shifted along the path.""";
            case "export": return """
                    export [<session/report#id>...] --out <file.psv> [--one-object] [--object <name,...>]
                           [--all-observations] [--no-magnitudes] [--check-schema] [--test-mpc <e-mail>] [--workspace <folder>]
                      Writes the objects' observations as an MPC ADES PSV file (the observations ticked in the
                      window, else six spread ones, unless --all-observations), with the submission details of your
                      SpacePixels settings, and lists what the MPC's checks would object to, and an object sent as a
                      new one that identify or itf has not checked. Faint movers are measured
                      in sub-stacks when needed. --one-object: the keys are the nights of one object; an unidentified
                      object's nights go into one tracklet under the earliest night's ID, as the MPC asks.
                      --object: a linked object (see 'object'), its nights as one object, with its recovered visits that
                      have a confirmed recovery verdict, at least two clear sub-stack centroids of signal-to-noise 5 or
                      more from the same site, a completed known-object check ('identify --object <name>') with no
                      agreeing unrelated known object, and no matching tracklet of that night in the MPC Isolated
                      Tracklet File; the others are listed as left out. Several objects
                      (--object A,B,C) go into one file, each its own tracklet.
                      Each observation gets its Gaia G magnitude, measured on the frames it came from and calibrated on
                      the Gaia stars of those frames (fainter ones to G 20 are fetched when the saved catalogue has too
                      few unsaturated stars); --no-magnitudes leaves them out.
                      --check-schema: checks the file against the official ADES schema (fetched once).
                      --test-mpc: also sends a file that passes to the MPC's test service, which checks it like a real
                      submission and never processes it, with this e-mail address; the submission ID is printed and
                      kept in the objects' files for 'evidence'. Nothing is ever sent to the real MPC service.""";
            case "evidence": return """
                    evidence --object <name,...> --out <folder> [--title <text>] [--subtitle <text>] [--by <text>]
                             [--about <file.txt>] [--reproduce <file.txt>] [--offsets <[label=]file.json>]...
                             [--frames <n>] [--ffmpeg <program>] [--browser <program>] [--find-orb <program>]
                             [--no-video] [--no-pdf] [--no-find-orb] [--check-schema] [--test-mpc <e-mail>]
                             [--workspace <folder>]
                      Writes an evidence pack of linked objects into the folder, for the people whose data they are in
                      or for a report: a summary (HTML, and PDF printed by Edge or Chrome when found), the ADES file
                      'export --object' would write, the positions with their offsets from the orbit (CSV), REPRODUCE.txt
                      (original frames, per-session 16-bit preparation and spacepixels-cli commands, with any per-session
                      manifest.csv files copied under manifests/), saved detection_config.json files under settings/,
                      SHA-256 checksums, and per object the three-way pictures of every night (stacked on the stars,
                      along the motion, and with the static sky subtracted), the object on each night, 3D orbit views
                      (perspective, top-down ecliptic and edge-on inclination, with an optional Find_Orb cross-check
                      overlay when Find_Orb is configured, on PATH or named with --find-orb), one labelled
                      picture per reported sub-stack, an animated GIF per night and, with ffmpeg, an MP4; then a README
                      and two zips, everything and the summary with the astrometry. Files are named after the folder.
                      --frames: frames per night for the pictures (default 40, spread evenly). --about: paragraphs about
                      the data, separated by blank lines. --reproduce: plain-text dataset download/acquisition notes
                      included at the top of REPRODUCE.txt. --offsets: one or more JSON files written by 'offsets'
                      (repeatable, with optional dataset label) to include a known-asteroid O - C astrometry table;
                      omitted, the pack summarises the detected sessions' saved Horizons predictions directly. --by: who
                      prepared it (default: the submitter in your settings). --check-schema and --test-mpc as for export;
                      earlier tests recorded by export are listed too, with the known-object and ITF checks.""";
            case "exclude": return """
                    exclude [<session>] [--folder <dir>] [--frames <n or file,...>] [--board <frame-check board>]
                            [--include] [--clear] [--workspace <folder>]
                      Leaves frames out of quality control, detection and Auto-Tune, as unticking Use in the window
                      does: they stay with their numbers and are listed as excluded by the user; the files are not
                      changed. Saved as excluded_frames.json beside the frames (a workspace session's prepared frames,
                      or --folder), and kept by later runs from the command line and the window.
                      --frames: frame numbers as reports give them (1 is the first) or file names, comma-separated.
                      --board: the frames marked Exclude on a frame-check board, which detection writes beside its
                      report (frame-check.board.json) when frames produce unusually many detections.
                      --include takes the named frames back; --clear takes every frame back. Without --frames,
                      --board or --clear, lists the excluded frames.""";
            case "board": return """
                    board <name> [--title <text>] [--remove <panel>] [--workspace <folder>]
                    board <name> [<session/report#id>...] [--object <name>] --panel <id> [--sessions <name,name,...>] [--frames <n>]
                          [--size <pixels>] [--no-stack] [--no-search] [--title <text>] [--note <text>] [--workspace <folder>]
                    board <name> --panel <id> --picture <png or jpeg> [--title <text>] [--note <text>] [--workspace <folder>]
                      An agent board for the user to review in SpacePixels (Agent > Open board): boards/<name>.board.json
                      in the workspace, or the file given. With objects, adds or replaces a blink panel that follows
                      them along their joint orbit: <n> cut-outs (3) in every session (all unless named) where the
                      orbit falls in the frames, centred on the prediction, sized to its uncertainty unless --size,
                      and per session the frames stacked along the orbit (up to 40), unless --no-stack. A session
                      where the objects were not detected is searched along the path, as recover does, when the
                      prediction is certain to 3′; where found, its cut-outs are centred there and keep the
                      prediction, else they show the prediction with its uncertainty ellipse. --no-search leaves the predictions. A session where the prediction is too
                      uncertain for its circle to fit in a cut-out gets none and is only listed (tooUncertain).
                      With --picture, a picture panel. Without either, lists the panels with the user's marks (real,
                      artefact, unsure), comments and what cannot be shown; --remove and --title change the board.""";
            case "transients": return """
                    transients <folder> [--output <dir>] [--exclude <excluded_areas.json>] [--screen-only]
                               [--clock-offset <+HH:MM|-HH:MM>] [--again] [--siril <siril-cli>]
                               [--keep-raw-cache] [--save-converted-frames] [--no-sensitivity]
                               [--save-candidates | --reuse-auto-tune | --regenerate-report]
                               [--auto-tune off|low|medium|high|maximum]
                               [--auto-tune-point-target <events/hour>]
                               [--streaks on|off] [--streak-sigma <sigma>]
                               [--streak-tracks on|off] [--streak-track-sigma <sigma>]
                               [--dotted-trails on|off] [--dotted-trail-sigma <sigma>]
                               [--dotted-trail-min-dots <n>] [--dot-chance-test on|off]
                               [--point-flashes on|off] [--point-flash-sigma <sigma>]
                               [--min-streak-length <px>] [--max-events-per-frame <n>]
                      Analyses one folder of fixed-camera (tripod) frames in camera coordinates: a screening pass
                      learns sky conditions, segments, foreground and hot-pixel masks, star shape and the star motion
                      model; a detection pass finds single-frame streaks, cross-frame streak tracks, dotted trails
                      and point flashes. Writes transient_report.html, transients.json, suggested_excluded_areas.json
                      and the pictures they reference into a new transients_<date>_<time> folder inside <folder>, or
                      into --output <dir>.
                      Frames are only read, never changed. Camera RAW files are decoded with Siril (--siril or the
                      saved Siril path); --save-converted-frames saves the decoded frames in a
                      prepared_<date>_<time> folder inside <folder>, and every later run on <folder> uses them for
                      RAW files whose size and time are unchanged, even without Siril. --screen-only stops after
                      screening. --exclude takes
                      rectangles from an existing excluded_areas.json file. suggested_excluded_areas.json lists boxes
                      around persistent null-event places as suggestions only (never applied); review them before
                      using them with --exclude, because a persistent cloud bank can repeat in one place too.
                      --clock-offset gives the camera clock's
                      offset east of UTC for UTC event times (for example +02:00); without it times stay as recorded.
                      An already complete transients.json in --output is skipped unless --again is given.
                      Detection options: --streaks, --streak-tracks and --dotted-trails are on at 6 sigma by default;
                      --point-flashes is off by default and uses 15 sigma when on; each kind has its own threshold
                      option; --min-streak-length defaults to 15 px for streaks and streak tracks.
                      --dotted-trail-min-dots (3 to 100, default 3) is the fewest dots in a dotted trail.
                      --dot-chance-test on (off by default) leaves out dotted trails, and dots joining a track,
                      that the frame's stray dots would make by chance.
                      A frame with more events than --max-events-per-frame (default 50) reports none of them and
                      is listed as having too many events, with or without Auto-Tune: a safety net for broken
                      frames. It counts the streaks, dotted trails and point flashes (when on) found in the frame
                      above their thresholds, a streak track once in each frame it crosses.
                      --auto-tune (off by default) samples up to three clean blocks, measures the negated-residual
                      null rate, chooses per-kind thresholds for the level (low 0.25, medium 1.0, high 3.0,
                      maximum 10.0 null events per hour; point flashes follow the level or
                      --auto-tune-point-target), verifies them, and applies them unless that kind's sigma option
                      was given. Sensitivity measurement is on by default (with Auto-Tune off it uses fixed
                      thresholds on selected clean blocks): 50 meteors, satellite tracks and point flashes per
                      brightness in separate time slots, with 90 % binomial intervals and separate merged,
                      wrong-kind and missed counts; --no-sensitivity skips it and the report says sensitivity
                      not measured.
                      Auto-Tune saves fixed_camera_auto_tune.json beside the frames. Add --save-candidates
                      to a full tuned run to allow --regenerate-report without detection. --reuse-auto-tune
                      runs detection with saved thresholds. Both use the last settings or the profile given
                      by --auto-tune, accept individual sigma overrides and skip sensitivity measurement.
                      Events on screening-flagged poor-condition frames are reported separately from the main
                      counts. Supported inputs in this version are the Java image formats JPEG, PNG, BMP, GIF and
                      TIFF; FITS and XISF are not yet read by this command.""";
            case "quality": return """
                    quality [<session>...] [--folder <dir>] [--profile <file>] [--workspace <folder>]
                      Runs standalone per-frame quality control without detection: background median and noise, FWHM,
                      elongation, star counts, uneven-sky structure, registration creep across 4x4 zones, and which
                      frames would be rejected and why (honouring saved excluded areas and excluded frames). With
                      --folder <dir>, runs directly on one aligned unsigned-16-bit monochrome folder without a workspace.""";
            case "tune": return """
                    tune [<session>...] [--folder <dir>] [--profile <file>] [--level low|medium|high|maximum]
                         [--max-frames <n>] [--out <profile.json>] [--workspace <folder>]
                      Runs calibrated Auto-Tune without detecting, returning measured star width, jitter, every profile
                      level's trade-off (low, medium, high, maximum) and the chosen settings for --level (default: medium).
                      --max-frames sets the candidate-frame cap; --out writes the tuned profile JSON (single session or
                      --folder only).""";
            case "profile": return """
                    profile [get|set|defaults] [<name> [<value>]] [--file <profile.json>] [--all] [--out <profile.json>]
                      Reads, validates or updates a detection profile file using SpacePixels' setting definitions and
                      engine rules. Without an action (or with 'get [<name>]'), lists visible settings (or one named by
                      field ID or GUI title; --all adds hidden engine fields) and any validation advisories.
                      'set <name> <value>' or 'set <name>=<value>...' validates and saves changes (to --out if given,
                      else --file or your saved profile). 'defaults' shows built-in defaults and writes them with --out.""";
            case "sky": return """
                    sky [<session>] [--folder <dir>] [--frame <n or file>] [--at <x,y[;x,y...]>] [--sky <ra,dec[;ra,dec...]>]
                        [--radius <arcsec>] [--workspace <folder>]
                      Converts pixel <-> RA/Dec on one frame (default: middle frame) through the session's Gaia-corrected
                      plate solution, and lists what lies within --radius (default 15") in the saved sidecars: proper-motion-
                      adjusted Gaia stars, VSX variable stars, SIMBAD deep-sky objects, predicted solar-system bodies at
                      mid-exposure, excluded areas and frame-border distance.""";
            case "sources": return """
                    sources [<session>] [--folder <dir>] [--frame <n or file> | --stack] [--profile <file>]
                            [--around <x,y>] [--radius <pixels>] [--limit <n>] [--workspace <folder>]
                      Extracts sources from one frame (default: middle frame) or the session's median stack (--stack)
                      using JTransient's extractor and saved excluded areas/frames. --around <x,y> with --radius (default
                      100 px) filters to a region sorted nearest first; otherwise sorts brightest first and caps at
                      --limit (default 200; 0 for all). Adds sky coordinates and nearest Gaia star match when WCS and
                      sky_catalogue.json are present, plus peak ADU and saturation flags.""";
            case "context": return """
                    context [<session>] [--folder <dir>] [--report <detections folder>] [--text] [--workspace <folder>]
                      Writes the prompt to paste into your own AI agent to discuss a session with it: where this
                      SpacePixels' command line and documentation are, the session's frames, workspace and latest
                      report (or the report named), and a summary of that report (frames kept and rejected, findings
                      per kind, faint-mover searches, transparency, settings that differ from the defaults). It points
                      to files rather than copying them. The site is named by its observatory code only. A workspace
                      of several sessions without a session named gives the sessions with their latest reports.
                      --folder names a session's frames (or the folder holding its prepared_ folder) without a
                      workspace, as the window's session. The prompt is in the result's 'prompt'; --text prints the
                      prompt alone instead of the JSON document. Reads only; writes nothing.""";
            default: break;
        }
        return """
                SpacePixels command line: headless detection for single folders and multi-session workspaces.
                Every command prints one JSON document; progress goes to the error stream. Exit codes: 0 done,
                1 internal error, 2 invalid input, 3 a setting or an earlier step is needed, 4 an external service
                or tool failed, 5 some sessions failed. @<file> reads arguments from a UTF-8 file, one per line;
                on Windows, use it for any text with " (the launchers split or extend arguments at quotes).

                  init <folder>      make a folder (single session or parent of sessions) a workspace
                  inventory          list the sessions and what each needs next
                  prepare            convert (XISF, .fz, 32-bit, colour -> 16-bit mono) and align with Siril
                  solve              plate solve, catalogue, plate correction, known-object predictions
                  detect             detect on one folder (--folder <dir>) or on workspace sessions
                  objects            the reports' objects with observations and artefact flags
                  identify           identify unknown objects with every known object nearby (no magnitude limit)
                  itf                look the objects up in the MPC Isolated Tracklet File
                  offsets            known asteroids' positions against JPL Horizons (O - C), an astrometry check
                  link               follow objects across nights, with a chance-link control
                  object             keep a linked object: its detections and measured places on other nights
                  orbit              fit an orbit to chosen objects and predict it
                  coverage           where an orbit falls in the sessions' frames
                  recover            look for an object along its predicted path in a session
                  stamps             pictures of chosen objects
                  export             MPC ADES observations of chosen objects
                  evidence           an evidence pack of linked objects: summary, pictures, animations, ADES file
                  exclude            leave frames out of quality control, detection and Auto-Tune
                  board              a board for the user to review in SpacePixels, and the user's marks
                  quality            standalone per-frame quality control and registration check
                  tune               run calibrated Auto-Tune and optionally write a profile file
                  profile            inspect, validate or update named settings in a detection profile
                  sky                pixel <-> RA/Dec and nearby stars, variables, DSOs, asteroids and masks
                  sources            extract sources in a frame or median stack (with optional region filter)
                  transients         analyse a fixed-camera folder: streaks, tracks, dotted trails and point flashes
                  context            a prompt to paste into your own AI agent to discuss a session with it
                  help <command>     the options of a command

                Workspace commands find the workspace in the current folder or one above it, or use --workspace.
                'detect', 'quality', 'tune', 'sky', 'sources' and 'context' accept --folder <dir> directly without a workspace; 'transients' takes the folder directly.""";
    }
}
