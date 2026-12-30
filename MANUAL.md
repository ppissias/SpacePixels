# SpacePixels User Manual

<sub><i>Many thanks to Klangwolke at Cloudynights and Duncan Warren for providing some of the test data used in this manual. DECam data from the [NSF NOIRLab Astro Data Archive](https://astroarchive.noirlab.edu/) were used to test and improve SpacePixels, and images from the all-sky camera of the [MMT Observatory](https://www.mmto.org/) to test and improve Meteor Watch. For more information about the camera and its software, see the [README acknowledgements](README.md#mmt-observatory-all-sky-camera-images).</i></sub>

SpacePixels searches your astrophotography exposures for moving objects and brightness changes. Give it a sequence of aligned sub-exposures to obtain an HTML report with candidate tracks, crops, animations, maps and optional variable-star light curves. Catalogue searches help investigate candidates; a detection or catalogue association is not, by itself, a confirmed discovery.

For overnight pictures from a camera on a fixed tripod, such as those of a meteor shower, use [Meteor Watch](#meteor-watch). It works on its own, without the steps below.

This manual walks through the everyday workflows with screenshots from real sessions. For the detailed meaning of every setting, hover the setting in the program: each one has a description. Watch the [latest video tutorial](https://youtu.be/LhA1izPFql0) or the [earlier tutorial](https://youtu.be/7XBdYh0Wn7A). The detection engine is documented in the [JTransient repository](https://github.com/ppissias/JTransient).

<a href="https://youtu.be/LhA1izPFql0" target="_blank" rel="noopener noreferrer">
  <img src="docs/images/video-tutorial-latest-thumbnail.jpg" alt="Watch the latest SpacePixels full tutorial on YouTube" width="320"/>
</a>

## Contents

1. [Before you start](#1-before-you-start): [install](#installing), [choose your data](#your-data)
2. [The main window](#2-the-main-window)
3. [Workflow: find moving objects in a session](#3-workflow-find-moving-objects-in-a-session)
4. [Reading the report](#4-reading-the-report)
5. [Identifying objects](#5-identifying-objects)
6. [Examples from real sessions](#6-examples-from-real-sessions)
7. [Other tools](#7-other-tools): [prepare exposures](#preparing-an-observing-session), [faint movers](#faint-movers-experimental), [variable stars](#variable-stars), [Asteroids & Comets](#asteroids--comets), [Blink](#blink-selected), [Image Stretch](#image-stretch), [iterative detection](#detect-iteratively-large-datasets), [Meteor Watch](#meteor-watch), [command line](#command-line)
8. [Detection settings in brief](#8-detection-settings-in-brief)
9. [Tips and troubleshooting](#9-tips-and-troubleshooting)

[Annex: What to avoid when preparing data](#annex-what-to-avoid-when-preparing-data) · [Annex: Preparing data with Siril](#annex-preparing-data-with-siril) · [Annex: Local Stellarium integration](#annex-local-stellarium-integration) · [Annex: Scientific references and algorithms](#annex-scientific-references-and-algorithms)

---

## 1. Before you start

### Installing

**Windows x64 installer:** download `SpacePixels-<installer-version>.exe` from [SpacePixels Releases](https://github.com/ppissias/SpacePixels/releases) and run it. It includes its own private Java runtime (Java 21 or newer); Java and WiX do not need to be installed on your computer. Setup installs for your Windows account, lets you choose the folder, and offers Start menu and desktop shortcuts. Repair and uninstall use that same folder. A later release suggests that folder on its folder page; you can still choose another. Start **SpacePixels** from a shortcut or the installed `SpacePixels.exe`.

The installer is unsigned, so Windows may show a SmartScreen notice. For an installer downloaded from the project's release page, **More info → Run anyway** proceeds. A new release is installed by running its installer; close SpacePixels first. Uninstall it through Windows **Installed apps**. Upgrades and uninstall leave settings in your home folder and your image datasets in place.

**ZIP/TAR distribution (Windows, Linux and macOS):** install Java 21 or newer, download and unpack the archive, then start `StartSpacePixels.bat` (Windows) or `./StartSpacePixels` (Linux, macOS). These archives use your installed Java. Download the application archive under **Assets**, not GitHub’s **Source code** archive, and extract the whole folder before launching. In PowerShell, run `.\StartSpacePixels.bat` from that folder.

The Windows installer also includes `spacepixels-cli.exe` for command-line preparation, solving, detection and reporting, and `injectStars.exe` for adding artificial moving stars to test images. The example detection profile is `app/config/default_detection_profile.json` under the installation folder; the archive's profile is `config/default_detection_profile.json`. The documentation of the installed version is in `app/docs` under the installation folder, and in `docs` in the archive: this manual, the [command line](CLI.md), the [Java API](API.md), the release notes and JTransient's description of how detection works (`ALGORITHM.md`), as Markdown text without the pictures, for reading offline and for your own AI agent.

The launchers allow Java’s heap to grow to 80 % of the memory available to the JVM; the process and operating system also need memory. Memory needs depend on image size, frame count and enabled analyses. As a guide, a tested 33-frame, 61-megapixel session needed about 11 GB of Java heap on a 16 GB computer; start with a smaller sequence if memory is limited. When a newer release exists, a blue **New version** button appears at the top right of the window, next to **Help**; click it to open the releases page.

### Your data

Use the individual calibrated, registered exposures that you would otherwise combine into a stacked image. SpacePixels compares those exposures to find changes. Prepare:

- **aligned (registered) sub-exposures**, so the stars stay in the same place in every frame;
- **calibrated** frames (darks and flats), although uncalibrated data also works, with more noise detections;
- frames from **one session and one camera setup**, all with the same size and exposure time;
- **timestamps** in the FITS headers (`DATE-OBS`), so speeds and object identification work. Without `DATE-OBS`, SpacePixels reads the exposure start from `DATE-BEG`, `MJD-OBS` or `MJD-BEG`, or from the Zwicky Transient Facility's `SHUTOPEN` and `OBSMJD`;
- **linear, unstretched** image values; do not apply denoising, star removal or a nonlinear stretch before detection;
- **zero-filled registration borders** retained around shifted frames; do not crop all frames to their common overlap.

See [Annex: What to avoid when preparing data](#annex-what-to-avoid-when-preparing-data) for operations to leave out during calibration and registration.

Detection needs at least three usable frames after quality control. Auto-Tune requires at least four input frames; variable-star photometry requires at least 20 after quality control and additional readiness checks.



Supported input includes 16-bit integer and 32-bit integer/floating FITS (`.fit`, `.fits`, `.fts`), tile-compressed FITS (`.fz`) and supported monochrome/RGB XISF. XISF supports unsigned 8/16/32/64-bit and floating 32/64-bit samples; unsupported containers or codecs are rejected. SpacePixels offers to convert what the detection needs (decompression, standard unsigned 16 bit, monochrome) when you import. Keep one sequence per folder: all files in a folder must have the same filename extension (case-insensitive), bit depth, sample scaling, size, layout, compression state and exposure time, and either all frames have timestamps or none. When the exposure times differ, for example 20 frames of 60 s and 2 of 120 s, import names the odd frames and offers to import only the largest set: it copies those frames into a subfolder such as `_exposure_60s` and imports that, and your folder stays as it is. Exposures within 2 % of each other, with a minimum tolerance of 0.1 s, count as the same, because many cameras record the measured exposure (60.0, 60.1 and 60.2 s).

32-bit floating-point frames from capture and processing programs normally hold values from 0 to 1. Professional pipelines, such as the Zwicky Transient Facility's, store detector counts (ADU) as floating-point values instead. SpacePixels recognises them by their level: when the median of every floating-point frame, not counting zero borders, is above 1.5, the sequence is converted like integer frames, one output level per ADU up to 65,535. A sky at 0 to 1 is always far below that level.

Compressed, 32-bit, signed/scaled 16-bit and RGB colour FITS offer **Format Conversion Required**: decompression and conversion write unsigned 16-bit monochrome FITS in one step, and the originals are kept. The negative-value choice applies once to the whole sequence.

**Where the frames go.** Import prepares a folder exactly as `spacepixels-cli prepare` does ([CLI.md](CLI.md)), with the same code. Everything it writes goes directly inside the folder you imported, the *source folder*:

- Frames that are already unsigned 16-bit monochrome and aligned are imported where they are; nothing is written.
- Otherwise the imported frames are published in a new `prepared_<timestamp>` folder there, with `preparation.json`, which says how they were made. Converted frames are renamed `frame_000001.fit`, `frame_000002.fit`, … in time order, and `preparation.json` names each original. After **Align with Siril**, the folder also holds Siril's `preparation.log`.
- On the way, import writes working folders beside it: `_spacepixels_prepared_mono16_…` (16-bit copies before alignment), `_spacepixels_xisf_mono16…` (FITS copies of XISF images), `_exposure_…` (the images of one exposure time) and `spacepixels_prepared_…` (Siril's working files). Folders left empty are removed at once. When the import is complete and working folders remain, SpacePixels lists them with their sizes and asks whether to remove them. The original images and the imported frames are never among them. The command line removes them without asking, unless `--keep-intermediates` is given.
- When you import a source folder that was prepared before, import offers **Open prepared_…** (the frames, with their plate solution, excluded areas and reports), **Prepare Again** (from the original images, into a new folder) or **Cancel**.

SpacePixels samples the first, middle and last frames for unusually sharp hot pixels. At import, suspicious data opens a warning with **Cancel (Recommended)** and **Proceed Anyway**. Before **Detect Moving Targets** or **Detect Iteratively**, the same samples are also checked for a shift of the stars. Cancel keeps the existing session; a detection declined at pre-flight creates no report. These sample checks do not certify every frame, and you should still use calibrated inputs.

**Alignment check.** Import checks the alignment of every frame, as `spacepixels-cli prepare` does. Each frame is registered by its stars on a reference frame: of the middle third of the session, the frame with the most stars among those quality control keeps (as detection runs it, with default settings), so a clouded or blurred frame is not chosen. The frames count as aligned when none lands more than 1 pixel from where it is, anywhere in the frame. The matching works on any rotation and on crowded fields. A frame takes from under a tenth of a second to about a second, depending on its size: 33 frames of 61 megapixels take about 20 s.

- Aligned frames are imported without a question.
- Otherwise import says **Frames Not Aligned**, with how many frames are off and by how much, or **Alignment Not Checked**, when the stars of a frame could not be matched. It offers **Align with Siril** (the default) when Siril is configured, and **Align with SpacePixels** for monochrome frames, with or without Siril, together with **Import As Is** and **Cancel**.
- A frame with very few stars (blank, clouded or tiny) is left out of the check, and fewer than three frames are not checked.
- A frame whose stars could not be matched but that quality control rejects anyway, typically one whose stars a tracking error or wind smeared, does not make the alignment unchecked: detection leaves it out. Import names it with quality control's reason in `preparation.json` (and in the question, when there is one), for example *frame 13 could not be matched; quality control leaves it out: Bright-star eccentricity spiked (Tracking error/Wind)*. This uses quality control with default settings; with your settings, quality control's registration check still watches every frame it keeps.
- **Align with Siril** runs the normal preparation recipe without additional calibration inputs, writes aligned copies in a new `prepared_<timestamp>` folder, and imports them after validation. The original frames remain unchanged. Alignment does not correct hot pixels or replace dark/bias calibration.
- In crowded fields Siril's star matching can fail on good frames: it keeps each frame's 2,000 brightest stars, and the order of the brightest changes with the seeing. SpacePixels registers the frames Siril skipped for that reason on Siril's reference, as long as the match is unambiguous (at least 100 stars and a quarter of them, a residual of at most 0.3 px). The preparation details and `preparation.log` name each one, and frames Siril left out for other reasons stay out. On a crowded test field where Siril registered 16 of 84 frames, this registered the other 68.
- **Align with SpacePixels** does the same without Siril, for monochrome frames. It is offered beside **Align with Siril** too. Each frame is registered by its stars on the same reference frame and resampled onto it bilinearly, as the Siril recipe does. The final frames are scaled and labelled as after Siril. A frame whose stars do not match unambiguously is left out and named in `preparation.log`. On 20 test frames, its aligned frames agreed with each other to 0.07 px (median), and Siril's to 0.08 px. Raw colour frames need Siril.
- When the frames are used as they are, import records the check in a `preparation.json` beside them, so the command line finds them as prepared too.

**Raw colour exposures.** A frame with one image plane whose header names a Bayer pattern (`BAYERPAT`) is a raw colour mosaic, as a Seestar or another one-shot colour camera writes it. A `BAYERPAT` of `NONE`, which some capture programs write for a monochrome camera, names no pattern. Import says so before anything else and offers three choices:

- **Prepare observing session…** opens [Preparing an observing session](#preparing-an-observing-session) on that folder and inspects it.
- **Import as monochrome anyway** imports the mosaics as they are. The colour pattern then stays in every frame.
- **Cancel** imports nothing.

If you import them anyway and the frames are misaligned, **Align with Siril** debayers them before registering. It uses the files' pattern, and the row order from the files (`ROWORDER`) or from the camera's preset; for a Seestar that is top-down. With neither, it is not offered.

A typical source is the folder of registered frames that your stacking program writes before it stacks them (for example the `r_*.fit` files of Siril or the registered frames of PixInsight).

If the exposures still need preparation, **Prepare Frames…** can run a separately installed Siril on private copies and then import the resulting sequence. See [Preparing an observing session](#preparing-an-observing-session).

With Deep Sky Stacker, open Stacking Settings and choose **Standard Mode** on the **Result** tab. The registered frames then keep a dark border where a frame was shifted which is useful for the analysis done by SpacePixels. On the **Intermediate Files** tab, tick **Create a registered/calibrated file for each light frame**, choose **FITS Files**, and leave **Compress FITS files** unticked. Import the folder of those frames. Screenshots of both settings are on the [Deep Sky Stacker export settings](https://github.com/ppissias/SpacePixels/wiki/Deep-Sky-Stacker-export-settings) page of the project wiki.

### Optional: plate solving

To get sky coordinates and identify objects, SpacePixels needs **one plate-solved frame** of the session. Many capture and stacking programs already write the solution (WCS) into the FITS headers; the file table then says `Yes` under **Solved**. Otherwise SpacePixels can solve a frame with [ASTAP](https://www.hnsky.org/astap.htm) (local, free; install it with a star database such as D50), with Astrometry.net (online, no installation), or with a local solver that answers like Astrometry.net, such as [Watney Astrometry](https://github.com/Jusas/WatneyAstrometry).

---

## 2. The main window

At larger display scales or text sizes, controls wrap onto more rows. If the main workflow area or the Star Mask Explorer sidebar needs more height, scroll within that area; the main frame table stays visible. Tab brings the focused control into view. The wide Auto-Tune results table scrolls horizontally within the Overview page.

![SpacePixels at start](docs/images/manual/ui-start.png)

The window has four tabs:

| Tab | What it is for |
|---|---|
| **Main** | importing frames and running the tools, in four groups from left to right: **1 Prepare**, **2 Astrometry**, **3 Inspect**, **4 Detect** |
| **Astrometry Config** | the plate solver and your observing site |
| **Detection Settings** | Auto-Tune and every detection setting |
| **Appearance** | desktop colours, interface size and an optional custom style file |

**Astrometry Config** is available before import, so you can choose ASTAP and enter your observing site first. Unsaved valid defaults stay in use when another folder is imported; importing does not save or discard them. **Detection Settings** opens once frames are imported. **Image Stretch…** under **3 Inspect** opens the separate stretch editor. SpacePixels works exclusively on unsigned 16-bit monochrome FITS frames: if you import RGB colour, 32-bit, signed/scaled 16-bit, compressed `.fz`, or XISF frames, SpacePixels offers to convert them linearly to unsigned 16-bit monochrome FITS in a new folder before opening the session (declining leaves the current session unchanged). Each group has a status under its heading that tells you what is ready and what is missing, and **2 Astrometry** and **3 Inspect** are marked optional. One action is highlighted as the next step: **Choose Folder…** with no frames, **Detect Moving Targets** once frames are imported, and **Open last report** after a run that wrote a report, until you change the settings. When a button is greyed out, its tooltip says why.

**2 Astrometry** shows a **Gaia DR3 / Gaia DR4** selector and the current **Gaia G** depth beside **Fetch Sky Catalogue**, and beside **Fetch Asteroids and Comets** what that fetch will use: the **V** magnitude limit (marked *frames' depth* when the frames reach fainter than the setting, see [Known asteroids and comets](#known-asteroids-and-comets)) and the observing site, chosen as the fetch chooses it. The site in the FITS headers comes first (*FITS header:* with its latitude, longitude and altitude), then a compatible IAU observatory code (*IAU*), then the latitude and longitude in Astrometry Config (*Site* with the name of the chosen site, or *Settings:*); an IAU code from the settings is followed by the site's name in brackets. Before frames are imported, it shows the settings. **Edit settings…**, below the asteroid/comet fetch button, opens Astrometry Config. The solver selection sits above **Plate Solve Selected**. The asteroid/comet readout uses two lines; coordinates are rounded to two decimal places, and the tooltip says where the site came from and gives the exact settings. These readouts follow valid edits immediately, including unsaved site changes. Once frames are imported, a line below them, starting *Saved:*, shows what this session already holds from earlier fetches: the Gaia release and star depth of the sky catalogue, the asteroid and comet depth with the site it was fetched for, and when each was fetched (UTC). *next fetch deeper*, *next fetch Gaia DR4* / *next fetch Gaia DR3*, and *other site now* mark a fetch that would now go deeper, switch Gaia release, or use a different site, so you can judge whether to fetch again; its tooltip has the details.

**4 Detect** says under its heading which settings are in use and, after this folder has a saved auto-tune, when that auto-tune was run. Below it is split in two. On the left, **Auto-Tune Settings** sits over a small box with the detection settings now in use: **Sigma**, **Grow** and **Min px** of the detection and of the star mask, then the mask overlap, the star jitter and the star width (*measured* until Auto-Tune sets it). **Edit settings…** in the corner of that box opens Detection Settings. On the right are **Detect Moving Targets**, **Detect Iteratively** and, once there is a report, **Open last report** and **Open output folder**.

**Help**, at the right end of the tab bar, holds **User Manual**, which opens this manual in your browser, **Tips**, **Acknowledgements** and **About SpacePixels**, which shows the version, the copyright and the license. Beside it, **[Meteor Watch](#meteor-watch) ▾** holds **Analyse frames…**, which searches a night of pictures from a camera on a fixed tripod without a session, and **Open last report** once one exists.

**Tips** opens a short **Did you know?** screen with a link to the manual for each tip. It also opens when SpacePixels starts, with a new tip each time, without blocking the main window. Untick **Show tips at startup** to stop that; **Help** keeps offering it.

![The Did you know? screen](docs/images/manual/ui-tips.png)

### Frame quality control

Before detection, **Run quality control**, above the frame list, checks **every imported monochrome frame**, regardless of the table selection, with the same quality settings and rejection rules as the detection engine. It measures registration coverage, stars, FWHM, elongation and sky/noise without running stacks, tracking or photometry. You can cancel it from the progress window.

![The frame table after quality control, with its verdict tints](docs/images/manual/ui-quality.png)

The frame table fills its **Quality**, **FWHM (px)**, **Stars**, **Elongation** and **QC reason** columns; the columns stay where they are. **Would keep** rows have a light green tint; **Would reject** rows have a light red tint. The toolbar above the list counts them, says **QC stale** once the settings have changed, and warns when too few frames would remain for detection.

A frame is left out for one of two reasons:
- **It reaches much less deep than the session's typical frame.** It has fewer stars than **Minimum Star Count** (0.6) times the session's median star count, because of cloud, haze, twilight or bad seeing. Stars are counted above each frame's own noise, so 0.6 keeps frames down to about half a magnitude shallower than the median frame.
- **Its stars are much blurrier or more elongated than usual** (FWHM and eccentricity limits).

A brighter sky alone is not a reason: each frame is measured against its own sky, and the depth a bright sky costs shows in the star count. **Strictness** on the Quality Control page sets these limits together:

| Strictness | Minimum Star Count | FWHM | Eccentricity |
|---|---|---|---|
| **Lenient** | 0.5 | 3.5 | 4.5 |
| **Normal** | 0.6 | 2.5 | 3.0 |
| **Strict** | 0.7 | 2.0 | 2.5 |

Quality control also checks that the frames are aligned on the stars (**Check Registration**, on by default): it follows the bright stars from frame to frame, over the whole frame and in 4 × 4 zones. A frame whose stars jump against the frames before and after it is left out with the reason *Registration jump*. Stars that slowly move during the session, for example at the edges of a wide field when the alignment does not correct lens distortion, leave light past the star masks that detection can take for moving objects. Quality control then shows **⚠ Registration** in the toolbar. Click it to see how far the stars move in each zone, in star widths (FWHM). When zones are flagged, **Exclude these areas** adds them to the session's excluded areas after you press it; run quality control again afterwards. When the whole star field moves, the frames were not aligned on the stars (for example aligned on a moving target): align them again on the stars. The two limits (**Registration Jump Limit**, 0.5 FWHM, and **Registration Creep Limit**, 0.3 FWHM) are expert settings on the Quality Control page. Every imported frame remains listed and selected frames stay selected; this check does not remove files or alter the input for a later detection run. That run evaluates quality again using its captured settings.

![Quality details of a rejected frame, with each measurement beside its session limit](docs/images/manual/ui-quality-details.png)

Select one frame and click **Quality details…**, or right-click a frame and choose it from the menu, for the verdict and full reason, with each measurement beside its session limit, including bright-star elongation, reference-star counts, sky median/noise and common image area. **Copy details** copies them as text. Missing evidence is shown as unavailable. The registration edge-fit RMS describes padding geometry, not residual alignment of stars. With too few frames, statistical session limits may be unavailable; registration/coverage exclusions still apply. If fewer than three frames would remain, detection would stop after QC.

**Uneven sky.** Quality control also measures how far each frame's smooth sky departs from the session's typical sky (**Sky structure**, in noise units, in Quality details and the report). A glow, haze halo or banding that only this frame has raises it. Above the limit (twice the noise, or 2.5 times the kept frames' median when that is larger) the Quality column says **Would keep · uneven sky**. It is a flag only: the frame is kept. Detection can break such a sky into many false single-frame streaks; look at the frame, and [exclude it](#excluding-frames) if it is spoiled.

#### Excluding frames

The first column of the frame table, **Use**, takes a frame out of the session's work: untick it, or select frames, right-click and choose **Exclude Frame** or **Exclude Selected Frames**. Quality control, detection (also iterative), Auto-Tune, Test Star Mask and Manual Transient Inspection then leave the frame out. It stays in the list, greyed, with its number, so frame numbers in reports and viewers do not change; reports list it as rejected with the reason *Excluded by the user*. An excluded frame does not count towards the session's quality limits, so a cloudy frame you removed does not move them. Its measurements are still shown after quality control, with **Excluded** in the Quality column. Tick **Use** again, or choose **Include Frame Again**, to take it back. Changing the exclusions marks quality-control results **Stale**.

The exclusions are saved beside the frames as `excluded_frames.json`, so opening the same frames again, here or with [`spacepixels-cli`](CLI.md#exclude), keeps them. The frame files are never changed. A new preparation into another folder starts with no exclusions.

Results belong to the open session. Quality control leaves out the session's [excluded areas](#excluded-areas) and excluded frames, as detection does. Changing detection settings or the excluded areas marks them **Stale** and removes the verdict tint until you rerun QC (or restore the captured settings). Importing another session clears them. A cancelled or failed check preserves the last completed result.

### Appearance and readable text

Open **Appearance**, which is available before importing frames. Choose **Dark**, **High contrast dark** (white text and clear borders on a near-black background), or **Light**. **Interface size (%)** ranges from 100 to 300 and enlarges text and controls together. It applies in addition to operating-system display scaling and any launcher scaling option.

**Theme** and **Interface Size** have separate bordered sections. **Custom style (advanced)** sits beside them, or below them when the window is narrow.

![The Appearance tab with the Dark theme](docs/images/manual/ui-appearance-dark.png)

Click **Save appearance**, then choose **Restart now** or **Later**. Restart now waits for any running task and pending saves before reopening SpacePixels automatically. Later keeps the current appearance until you next start the application. The selected size and colours are applied before any windows open. **Restore defaults** selects Dark at 100% and clears the custom style file; click Save and restart to keep that choice. The preferences are saved independently as `spacepixels_appearance.json` in your home folder. Image zoom, image stretch and the HTML report retain their separate presentation controls.

Hover over **Browse…**, **Clear**, **Save appearance** or **Restore defaults** for a description of the action.

![The same Appearance tab with the Light theme applied](docs/images/manual/ui-appearance-light.png)

Appearance inputs keep compact widths that fit their values and options. Viewer and configuration windows have minimum sizes based on their controls and the current font size. On a display too small for all controls at once, scroll or Tab through the control area to reach the rest.

For an editable stylesheet, copy `config/appearance-example.properties` from the archive (or `app/config/appearance-example.properties` from the Windows installation) to a writable location, edit it, and select it with **Browse…**. After you choose a file, SpacePixels offers **Save and restart** to apply it, or **Keep editing** to leave the selection in the form without saving. Restart follows a successful save and waits for running work. The example is intended for Dark or High contrast dark. The UTF-8 file uses FlatLaf properties such as `@background`, `@foreground`, `SpacePixels.helpForeground`, `SpacePixels.linkForeground` and `defaultFont`; unspecified values come from the selected theme. Save and restart after editing the file. **Clear** removes the override when you next save. If the file cannot be read, startup uses the selected built-in theme and explains the problem on Appearance; a failed save keeps the previous preferences.

---

## 3. Workflow: find moving objects in a session

This is the main use of SpacePixels: **import → Auto-Tune → Detect → read the report**. The screenshots come from a session of 33 two-minute frames of a 61-megapixel camera. They illustrate several runs of that session, so finding numbers and counts can differ with the settings and software version.

### Step 1: import the frames

An empty window asks for a folder. Click **Choose Folder…** (the highlighted button in the middle of the window, or **Import Aligned Frames…** in **1 Prepare**) and choose the folder, or simply drag the folder onto the window.

For exposures that still need calibration or alignment, use **Prepare Raw Frames…** beside that button, or **Prepare Frames…** in **1 Prepare**.

![The imported session](docs/images/manual/ui-imported.png)

The table lists every frame with its number, as the viewers and reports count it, its size, time, exposure and whether it is plate-solved. The statuses confirm what SpacePixels found: here *Monochrome, 33 frames* and *33 / 33 solved*. If this folder already has a saved auto-tune, the status of **4 Detect** names the profile and when it was run, and the box under **Auto-Tune Settings** shows those detection settings. If the frames are in RGB colour, compressed, XISF, 32 bit or signed 16 bit, SpacePixels offers linear conversion to unsigned 16-bit monochrome during import (leaving the originals untouched). SpacePixels also inspects the frames for uncalibrated hot-pixel density and star alignment; if frames lack calibration or registration, a warning dialog prompts you to cancel (recommended) or proceed anyway.

The **Run** line below the workflow groups lists the configured analyses and makes their frame scope explicit. Normal detection uses the whole imported sequence; Blink uses the selection; Preview opens the sequence from the selected frame (or the first). Auto-Tune builds its candidate pool from the whole imported sequence; its candidate-frame limit still applies. It measures only on frames that quality control would keep, as detection does. Variable-star photometry must also pass its runtime readiness checks. Report-category choices affect exported presentation, while these analysis switches control computation. **Open output folder**, under **Open last report**, opens the completed report's directory; it never starts detection.

The buttons say what the selection means for them: **Preview Frame 3** starts on frame 3, **Blink Selected (5)** blinks those five frames (with fewer than three selected, **Blink All** blinks every frame), and **Plate Solve Frame 3** solves that one frame, the first of several selected. The toolbar above the list counts the frames and the selection; **Clear selection** selects none again.

### Step 2 (optional): plate-solve one frame

If **Solved** says `No`, select one frame and click **Plate Solve Selected** in **2 Astrometry**, which then names the frame, such as **Plate Solve Frame 1**. One frame is enough, because the frames are aligned. Set up the solver on the **Astrometry Config** tab:

![Astrometry Config](docs/images/manual/ui-astrometry.png)

- **ASTAP Executable Path**: choose `astap.exe` (or the ASTAP program on Linux and macOS) and click **Check**. Or pick **Astrometry.net (online)** under the Plate Solve button, which needs nothing installed.
- **Astrometry.net Account**: **Anonymous** (the default) needs no account. To solve with your own account, choose **My API key** and paste your key: sign in at [nova.astrometry.net](https://nova.astrometry.net) and find it in the **My Profile** section of the dashboard. Your uploads then also show up on your Astrometry.net profile. **Check** logs in without uploading anything. The choice and the key are saved at once, the key in plain text in `spacepixels_app.json` in your home folder. Either way, images are submitted as private. Anonymous uploads all belong to one Astrometry.net account shared by every anonymous user, so SpacePixels uploads a copy of the frame without your site location (`SITELAT`, `SITELONG`, elevation and similar header cards) or the observer and site names; the frame on disk is not changed and the solve is the same.
- **Local Solver (Astrometry.net API)**: a plate solver on your computer or network that offers the same web API as Astrometry.net. Enter its **Address**, such as `http://localhost:5000/`, and its **API key** if it asks for one; **Check** logs in without sending a frame. Once an address is set, **Astrometry.net (local)** is offered beside the other solvers under **2 Astrometry**. [Watney Astrometry](https://github.com/Jusas/WatneyAstrometry) is one such solver: free, and blind solves take a few seconds. Download its solver API (`watney-solve-api`) and a quad database, start `watney-api`, and enter the key from its `apikeys.yml`. Its Astrometry.net compatibility (`enableAstrometryNetCompatibilityApi`) is on by default. SpacePixels sends the same copy without your site and names as for Astrometry.net, and fetches the solution (WCS file) as soon as the solve ends, because a local solver keeps its results only for a while (Watney for ten minutes). The frame's header then records *local solver (Astrometry.net API)* as the source. Watney's solution is a plain TAN projection without distortion terms. An address ending in `/api`, as other programs take it, also works.
- **Observing Site**: your latitude, longitude and altitude, or your IAU observatory code, make the object identification exact for your location. You can keep several named sites, for example home and a dark-sky site: choose one under **Site** and it is in use at once; **New** adds an empty site to fill in, **Delete** removes the selected one, and **Site Name** renames it. Each site keeps its own edits until you press **Save**, which keeps all sites and the chosen one for the next start; **Revert** returns to the saved ones. A configuration from an earlier version keeps its site as the first, named *My site*. The asteroid and comet predictions record the name of the site they were fetched for. When the FITS headers contain the site (`SITELAT`/`SITELONG`, `OBSGEO-B`/`OBSGEO-L`, `LAT-OBS`/`LONG-OBS`, `OBSLAT`/`OBSLON` or `LATITUDE`/`LONGITUD`), SpacePixels uses them; **Fill Site from FITS Header** copies them into the fields. A site in the headers describes the frames you loaded, so it also comes before the IAU code wherever a lookup accepts coordinates: JPL Small-Body Identification and **Fetch Asteroids and Comets**. SkyBoT accepts only codes and always uses the configured one. The **Location** column of the frame list shows the header site, or the observatory's name (`OBSERVAT`) when the headers give only that. **Site Altitude (m)** is the height above the WGS84/GPS reference ellipsoid. Valid FITS elevations (`SITEELEV`, `OBSGEO-H`, `OBSALT`, `ALT-OBS`, `ELEVATIO`) take priority; otherwise the configured altitude is used. Leave it blank to retain the 0 m assumption. Save, Revert and Fill Site from FITS Header include altitude. The main-screen readout shows it only when configured; its tooltip retains the exact value.
- **Sky Catalogue (Annotate)**: which Gaia data release **Fetch Sky Catalogue** downloads (**Gaia Release**: **Gaia DR3** by default at epoch J2016.0, or opt-in **Gaia DR4** at epoch J2017.5, synced with the selector beside **Fetch Sky Catalogue**), how faint the stars are (**Star Depth**, see [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars)), how faint the asteroids and comets are that **Fetch Asteroids and Comets** asks for (**Asteroid and Comet Depth**, see [Known asteroids and comets](#known-asteroids-and-comets)), and an optional **ESA Gaia Archive Account** (free ESA Cosmos username and password; when set, SpacePixels queries ESA Gaia first for either release using your private queue instead of the shared anonymous pool and still falls back to same-release mirrors — VizieR and ARI Heidelberg for DR3, ARI Heidelberg for DR4 — with a **Check** button that tests login without fetching sky data; stored in plain text in `spacepixels_app.json`).
- **GPU acceleration (faint movers)**: lets you choose **First pass compute** (**Auto (recommended)**, **Always GPU**, or **Always CPU**), select a **Graphics device**, and run **Test GPU** in the background to verify exact OpenCL parity and measure GPU speedup over the CPU (results are cached under `spacepixels_opencl_cache` in your home folder).

ASTAP checks run in the background and show **Checking ASTAP installation...** while inspecting the program and nearby star databases. Selecting a different executable supersedes an older check without freezing the window. Application-default saves also run in the background; a failed save leaves the valid settings in use, with a warning so you can retry.

After a successful solve, SpacePixels offers to write the WCS solution into the frame. This preserves all image pixels, tile compression and additional FITS extensions, and verifies the complete updated file and WCS before replacing the original. Whole-file archives such as `.fits.gz` must be decompressed before import. Closing SpacePixels during a solve waits for solver cleanup; an accepted header write finishes before exit.

When SpacePixels prepares frames with Siril, it preserves an original plate solution's approximate field centre and pixel scale as separate solving hints. One solved input can supply hints for the overlapping prepared sequence. The aligned frames still show **Solved: No** until a fresh solve succeeds: old pixel-to-sky coordinates are not copied back. ASTAP and Astrometry.net use these hints to restrict the new search, which can help with small, deep fields. Without usable preparation hints, both retain blind solving. ASTAP writes no unused annotated JPEG; any older JPEG alongside the frame is preserved.

Without a plate solution you can still detect, blink and inspect objects in pixel coordinates. Sky-coordinate overlays, coordinate-based catalogue searches and some calibrated diagnostics require astrometry. With one, **Fetch Sky Catalogue** in **2 Astrometry** downloads the stars, deep-sky objects and variable stars of the field, and **Fetch Asteroids and Comets** asks JPL which known asteroids and comets cross it; the viewers can then draw both on your frames (see [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars) and [Known asteroids and comets](#known-asteroids-and-comets)).

SpacePixels reads TAN, TAN-SIP and TPV plate solutions, including TPV distortion terms used by ZTF. The frame list's **Solved** column says **Yes** only when the header contains a solution SpacePixels can use. Registration replaces the original WCS, so registered frames may need a new plate solve.

### Step 3: Auto-Tune

Open **Detection Settings** (or click **Edit settings…** in **4 Detect**). The **Overview** page is where you start:

![Auto-Tune running](docs/images/manual/ui-autotune-running.png)

Click **Run Auto-Tune**, or **Auto-Tune Settings** on the Main tab (or press **Ctrl+T**), which opens this page and starts the calibrated tuner with the sensitivity profile chosen here. It measures your own frames: how sharp the stars are, how much the stars jitter, how many noise detections each setting produces and how faint a test star each setting still finds. The star sharpness it measures becomes **Star Width (FWHM)** on the Overview, with the other tuned values; the faint-streak and faint-mover searches and the registration check use it. This takes from a few seconds to a few minutes. While it runs, the button reads **Tuning…** and the progress window shows a **Live view**, updated at most every three seconds. It shows the current frame, sampled regions, reference crops, trial star masks and artificial-star recovery as those measurements become available. Pink marks the star mask; artificial stars are cyan before testing, green when recovered and orange when missed or vetoed. Regional pictures show a central detail so the markers remain visible. The caption identifies the trial settings and distinguishes extraction before the mask veto from recovery after it. Some trials deliberately recover fewer stars; these are tests, not discovered objects or a steadily improving result. Short phases may finish between pictures. **Hide picture** also stops the work of making pictures and shares its saved choice with detection. **Preview Frame** on this page opens the same preview as **Preview Frame** on the Main tab.

![Auto-Tune results](docs/images/manual/ui-autotune-done.png)

**Preview Frame** is directly below **Min Detection Pixels** in **Detection in each frame**, before the **Star mask (master map)** group. The two groups have divider lines, so the preview stays with the per-frame settings it uses.

**Star Width (FWHM)**, below **Base Star Jitter Radius**, is the stars' width as a Gaussian FWHM in pixels: the core of bright, isolated, round stars, measured from the area above half their peak. Auto-Tune measures it and fills it in. At **0**, the default before Auto-Tune, each detection run measures it the same way on the frames it keeps, and the report says which width was used and where it came from. Like the other tuned values, it is saved with the settings, so run Auto-Tune again, or set it to 0, for frames from another telescope or a night with different seeing.

The table shows a ready set of settings for each **sensitivity profile**:

| Profile | Use it when |
|---|---|
| **Low** | you want very few false candidates: bright objects only, a short report |
| **Medium** | a clean report that still reaches fairly faint objects |
| **High** (default) | the usual choice: close to the noise level, with a manageable number of candidates to review |
| **Maximum** | you search for one faint object, or have a small sensor: the faintest objects, with many more candidates |

The columns tell you what to expect: **Expected noise detections** is about how many false single detections the session will produce (most are rejected later because they do not form a track), **Test stars found** and **Detection limit (SNR)** say how faint the profile reaches, and **Sky masked** is how much of the sky is covered by the star mask (objects crossing bright stars there are not detected).

The profile chosen in **Apply after run** (High by default) is applied as soon as the run finishes; SpacePixels remembers your choice. To switch, select another row and click **Use Selected Profile**. The changed settings are marked with a blue name and a dot, and **Save** keeps them for the next start.

**Show Auto-Tune Chart…** draws, for the profile you pick, the false detections against the share of test stars found (the budget is the vertical line, and the marked point is the setting that was chosen) and the recovery of test stars by brightness for that setting. In the picture the selected profile is Maximum, the one last chosen in **Apply after run**.

![The Auto-Tune chart](docs/images/manual/ui-autotune-chart.png)

The result is also written next to the frames, as `auto_tune.json`, in the same way as the sky catalogue. The file keeps the chosen settings and this chart, not every combination the tuner tried. An older, much larger file is rewritten in this smaller form the next time that folder is imported. Importing that folder again shows when Auto-Tune last ran. The profile in **Apply after run** is selected from the saved result when that result has it, so detection can use it without measuring again. **Run Auto-Tune**, **Auto-Tune Settings** and **Ctrl+T** always measure again and replace the saved result.

### Step 4: detect

Click **Detect Moving Targets**, on the Main tab or at the top of Detection Settings, where it stays on every page (or press **Ctrl+D**). A progress window shows each stage.

Below the progress bar, the **Live view** shows a small picture of the work under way. A new picture appears at most once every 3 seconds, including when the stage changes. A short stage may show nothing, and the last picture stays until a new one is allowed. Nothing is repeated in a loop.

- a frame as it loads, with its number and observation time, and each frame the quality check reads before Auto-Tune;
- while drift and registration are measured, the frame just measured;
- during source extraction, the frame just processed, with detected sources ringed;
- the stationary-sky reference (the median of the kept frames) as soon as it is built, while its stationary stars are found, and again while the report builds the enhanced stack;
- during **Faint Streak Search**, a completed frame with provisional streak candidates ringed. The progress text shows how many frames have been searched;
- one picture from the running stage: a slow-mover candidate, the star mask or a track found so far, a local-rescue candidate, or photometry measurements. During photometry the view cycles through sampled stars and can show a variable-star crop beside its current light curve; a candidate and its curve can also appear when photometry finishes. Candidates are marked **provisional**: later stages and your report choices can still leave a finding out. The caption gives the counts so far, and a stage that finds nothing says so;
- the report's pictures, such as the track map and object crops, as they are written; an animation's frames as they are written; and each object whose light curve is being measured.

The pictures are drawn away from the detection's own work: on a large test session they added about a second to a run of more than ten minutes.

During **Faint-mover search**, the view shows a bounded crop of an example input frame, the active tile and a trial-motion line. The trailed search does the same, after showing each frame as its residuals are prepared, and the tile timed to choose the fastest motion is shown too. The line is a search hypothesis, not a retained candidate. Updates share the three-second picture limit. Progress text reports estimated work within the phase and completed tiles, including while one tile is still searching. Completion, a skipped search and time-limited partial coverage have distinct messages.

The text above the picture is the progress. **Hide picture** removes the view and the work of making its pictures, and SpacePixels remembers the choice. **Detect Iteratively** shows the same view, including its optional Auto-Tune, clears it at the start of each pass and names the pass in the caption. The pictures are copies for display only: the tuned settings, detection results and report are the same with the view shown or hidden.

**Frames with many detections.** When a kept frame produced far more single-frame detections than the session's usual (more than 10, and more than five times the usual per frame), the completion message names it and offers **Review Frames…**. Such a frame usually has a glow, haze or banding of its own, which detection breaks into many false streaks. Detections along one straight line, such as a satellite trail, count once, so a trail alone does not flag its frame. **Review Frames…** opens a board with one panel per frame: the frame less the session's median, smoothed, so that sky only this frame has shows light, with its detections circled and trails drawn, and a note with the counts and the frame's sky structure. Mark each frame **Exclude** (1) or **Keep** (2), then click **Exclude Marked Frames and Run Again**: the frames are [excluded](#excluding-frames) and detection starts again with the same settings. **Exclude Marked Frames** only excludes them. The board is saved in the report folder (`frame-check.board.json`), so you can open it later from **Agent ▾ → Open board…**.

**Cancel** in the progress window (or closing it) requests that the run stop; the status bar says it was cancelled after its workers finish cleanup. This works for the detection runs, Manual Transient Inspection, Test Star Mask, Auto-Tune, import, stretched-copy export, Plate Solve and Meteor Watch (including a Siril RAW batch under way).
- **A run that doesn't stop.** If it hasn't stopped after a while, the button offers to exit SpacePixels instead.
- **What can't be cancelled:**
  - Writing the plate solution into a frame must finish, so the file is not left half written.
- **Plate Solve:** progress shows the solver phase and elapsed seconds. Cancel stops the local ASTAP process, or interrupts the local Astrometry.net request and stops polling. A remote job already accepted by Astrometry.net may continue on its server. The total solve budgets are 2 minutes for ASTAP and 15 minutes for Astrometry.net, online or local, followed by cleanup; a local solver may have a shorter limit of its own (Watney's is 30 seconds by default). Failed or cancelled ASTAP runs restore pre-existing solver sidecars; the source FITS file is unchanged.
- **How fast it stops:** detection and Auto-Tune check cancellation inside their computation, without waiting for the next progress message. Report writing checks between sections and items. Reading an individual large FITS file or another operation already in progress can still delay stopping; resources remain owned until that work and its cleanup finish.
- **What a cancelled run leaves:**
  - A cancelled detection removes the report folder it was writing.
  - A cancelled iterative run keeps the passes it finished, with an index page that says the run was cancelled, and removes the pass it was writing. When no pass had finished, it also removes the converted copy of the frames it made for the run.
  - **Export stretched copies…** keeps the copies written so far.

SpacePixels checks the quality of every frame (blank, blurred or failed frames are left out), builds a star mask from the median of the frames, extracts candidate transient sources in each frame, links the detections into tracks, and writes the report with crops and animations of the included findings. When it finishes, it offers to open the report:

![Detection finished](docs/images/manual/ui-complete.png)

The report is a folder named `detections_<date>_<time>` next to your frames; open `detection_report.html` in it with any browser. **Open last report**, under the Detect buttons of the Main tab, opens the newest report of the session at any time, also after you restart SpacePixels and import the folder again.

On Windows, detection warns before starting if estimated report asset paths could reach the classic 260-character limit, with the option to cancel and move the dataset to a shorter path. This estimate includes report subfolders and iterative pass folders. If files actually reach the limit, the completion message and a notice at the top of the report count affected pictures and other files. The files may exist but be inaccessible to the browser. Move or copy the entire report folder to a shorter location, keeping its contents together; its relative asset links continue to work. The warning applies regardless of the Windows long-path setting, because support also depends on the browser or tool. Linux and macOS do not receive this Windows warning.

Inside the report folder, `detection_report.html`, its `report.css` and `report.js`, `report-custom.css`, `report-data.json` and `detection_config.json` (the settings of the run) are at the top, and the pictures are in folders: `field` for the pictures of the whole field, one folder for each kind of result (`moving_targets`, `streak_tracks`, `single_streaks`, `anomalies`, `slow_movers`, `faint_movers`, `local_rescue`, `local_activity`, `variable_stars`, `camera_fixed` and `common_motion`), `unclassified_frames` for the Unclassified Transient Inspector, `diagnostics` for the pictures of the Diagnostics, and `enhanced_stack` for the [enhanced stack](#overview) as a FITS file. The photometry CSV files are in `variable_stars`, the faint-mover CSV and review assets in `faint_movers`, and the slow-mover position CSVs in `slow_movers`. A folder is there only when its kind of result has pictures. The file names say what a picture shows, so a copied picture still makes sense on its own. To keep or send a report, copy the whole folder. Reports written by earlier versions keep their own layout and still open.

If a run finds a very large number of objects, a summary first lists them by kind and asks whether to generate the report. Moving-object tracks, streak tracks and single streaks are always included. Each other group that this run measured, and that found something, has an **In report** box, ticked to start with. Untick a group to leave it out of this report: its section, crops and animations are not written, and the line under the list says how many of these detections the report will still include. Beside the single-frame anomalies, **cards for the first** sets how many anomaly cards to draw, from none to all of them; it starts at all of them. Cards take most of the time and disk of a large report; the mosaic still shows the first 40, and the report data and the viewers keep every anomaly. A group you had switched off before the run is not listed. The detection settings are not changed, so the next run still measures those groups. Many tracks or anomalies usually mean the settings are too sensitive for this session: try a lower profile.

---

After detection, return to **Blink Selected** to check the findings against the actual frame pixels: the side panel's **Report findings** shows the last run's moving object tracks (T), streak tracks (Shift+T), variable candidates (V), faint-mover fits and other findings. In **Preview Frame**, **Raw detections** (D) overlays point sources and streaks extracted with the current per-frame settings, and the side panel adds the last full run's findings. **Manual Transient Inspection** shows the run's findings too. Zoom to 100 % or more to inspect the detected pixels; use the eye switches to compare with the unmarked image. Importing the folder again restores the findings from its newest compatible completed report, including compatible iterative passes (see [Blink Selected](#blink-selected)).

## 4. Reading the report

The report starts with an overview and any measured dither & drift diagnostics, then the results. **Likely Artifacts** and **Diagnostics** come near the end and start collapsed; click a heading to open it. The sections follow the kinds of results:

| Result | What it is | Typical objects |
|---|---|---|
| **Moving-object tracks** (T#) | a point that moves in a straight line at a steady speed through several frames | asteroids, comets |
| **Streaks** (S#) and **streak tracks** (ST#) | elongated trails, in one frame or several | satellites, aircraft, fast asteroids |
| **Single-frame anomalies** (A#) | a bright point in one frame only | flashes, glints, cosmic rays |
| **Slow-mover candidates** (DS#) | an elongated shape in the stack of all frames | very slow asteroids and comets |
| **Faint mover candidates** (FM#) | weak signals added along trial motions through the frames | unverified faint point-like movers (experimental, optional) |
| **Local rescue candidates** (LR#) and **activity clusters** (LC#) | faint detections that line up or cluster | very faint movers, to be checked by eye |
| **Variable stars** | stars whose brightness changes | variable stars (optional analysis) |
| **Likely artifacts**: camera-fixed groups (FC#) and common-motion groups (CM#) | detections the pipeline set aside; collapsed near the end of the report | hot pixels, dust, registration residuals |

### Overview

![Report summary](docs/images/manual/report-summary.png)

Under the title, one line describes the session: field, date and time span, frames kept, exposure, camera and whether the frames are plate-solved. The **Jump to** bar below it stays at the top of the window and leads to every section, with its count. The **Overview** has a card for each kind of result that was written (click a card to jump to it) and lists what was not found. A group left out of this report is named in that line. The results come first. The processing details (quality control with the rejected frames and their reasons, configuration, star mask, extraction, track linking, and the time taken by each detection step) are collected in the **Diagnostics** group near the end. It starts collapsed; a link into Diagnostics opens the relevant group automatically. A line under the cards links to it, with the frames kept and rejected.

![The session, with the catalogue and the detections: NGC 2236, NGC 2251, IC 448 and the Monoceros Nebula](docs/images/manual/report-session-picture.png)

Below the cards is **the session**: the enhanced stack of the frames kept (their median stack when **Enhanced Stack** is off), with switches over it.

The session and **Map of All Detections** use translucent annotations so the sky remains visible through the labels and markers. Category colours, symbols and clickable identifiers stay the same. Variable-candidate field maps also use translucent annotations and smaller labels.

- **Detections** (on at first) draws every result with its label and colour, as on the detection map. The legend below the picture explains the prefixes and gives their counts: T for moving-object tracks, ST for confirmed streak tracks, A for single-frame anomalies, and so on. The number identifies the object; A12 is single-frame anomaly 12.
- **Detected variables** marks the measured variable-star candidates V1, V2 and so on in magenta. Click a label to open its candidate card. These measured candidates are separate from the known variables on the Catalogue layer.
- **Data area** (on at first) outlines in blue where every kept frame has image data, a few pixels in from the black registration border and the image edge. A sentence under the picture gives its share of the frame and, when one frame alone costs a noticeable part of it, names that frame. The detection map shows the same outline.
- **Star mask** shows in red what the detection treated as stars: hover over the button to see it, click to keep it.
- **Catalogue** names what is known in the field: Messier, NGC, IC and Sharpless objects with their outlines and common names, bright stars with a proper name, and the brightest variable stars with an old designation (at most 15). It needs the sky catalogue, fetched before **Detect Moving Targets** (see [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars)). Survey numbers that nobody knows are left out.

Click the picture for the full-size stack.

**Enhanced stack.** With **Enhanced Stack** on (Detection Settings → Report, on by default), the report combines the frames kept into a less noisy picture than their median: a mean that leaves out hot pixels, satellite trails and other values that stand out in one frame, and gives noisier frames less weight. It shows fainter detail with less noise. It is the picture under the session, the Map of All Detections, the footprint and cluster time maps, the variable-candidate map and the Unclassified Transient Inspector, in the report and in their full-size files. These pictures use an automatic asinh stretch: it lifts faint structure just above the sky, such as dust, faint galaxies and faint stars, and compresses bright stars instead of clipping them. Its strength is set so that the sky is drawn at about 15 % of white, whatever the sky level and the brightness range of the session; the Auto Stretch settings do not change it. The detection itself still compares each frame with the median stack: the Diagnostics show that median stack, and the cutouts of the findings show the frames. The enhanced stack is also saved as a 32-bit floating-point FITS file, `enhanced_stack/enhanced_stack.fits`, linear and in the units of the frames, for processing in other programs. Its header gives the target, the instrument, the start and end of the frames, their number and total exposure and the plate solution, but not the observing site; pixels that no frame covers are NaN (not a number). The file needs about 4 bytes per pixel, about 240 MB for 61-megapixel frames, and building it took about 10 seconds for 28 such frames. Switch it off to save that disk space and time; the report then shows the median stack.

The toolbar provides **Pause animations**, **‹ Step** and **Step ›** (active while paused to step frame by frame), an interactive **Speed** control (from 0.25× to 4×, with the SpacePixels GIF Blink Speed setting as the default 1× starting speed), **Previous finding**, **Next finding**, a finding selector, and **Report data JSON**. Animations are rendered dynamically from image frame sheets, allowing immediate speed adjustment of all animations at once without reloading the page. Pausing freezes playback and enables frame stepping. Each animation also includes a dedicated **GIF** badge link to download or open the standalone GIF. Reports honour the browser's reduced-motion preference. Most images below the first picture load as you scroll. Mixed exposures and filters are identified in the session header.

**Theme** switches the page between **Dark** (the default) and **Light**, and **Text** sets the size of the text and controls (**Small**, **Normal**, **Large**, **Extra large**); the astronomical pictures keep their size and their dark background in both themes. The browser remembers both choices for the next report when it allows pages to store settings; otherwise each report opens in the defaults. Finding colours are the same in the cards, the legend, the maps and the labels; on the light page they are darker shades of the same colours, so they stay readable.

**Your own report style.** Each report folder holds a `report-custom.css`, which the report applies after its built-in styles in `report.css`, so its rules take precedence. Edit it in a text editor and refresh the browser to see the change; it changes that report only. Every colour of the page is a named role, such as `--sp-page` for the background or `--sp-accent` for headings and highlights. `config/report-custom-example.css` in the archive (or `app/config/report-custom-example.css` in the Windows installation) lists every role of both themes with its built-in value: rules for `:root` set the dark theme, rules for `:root[data-theme='light']` the light theme. Other CSS works as well, for example a different font. The pictures of the sky and the marks drawn into them keep their colours. To give every new report your style, choose your file as **Report Style File** (Detection Settings → Report Visualization, an expert setting); each new report gets a copy of it, so the report folder still works on its own, offline and on another computer. Without a chosen file, `report-custom.css` holds only a comment on how to use it. The iterative summary pages read a `report-custom.css` in their folder in the same way.

**Faint streaks.** Detect Moving Targets also searches every frame a second time for streaks too faint for the normal detection, on a copy smoothed to the size of the stars (the **Faint Streak Search** setting, on by default). Such a trail is often visible by eye along its length although none of its pixels stands out. The streaks it finds extend or join the normal streak tracks or appear as new streaks; normal streaks keep their tracks. Their cards say **Found by the faint-streak search**, or **Includes N detections from the faint-streak search** for a track that also has normal detections, and each such detection's figures are marked as measured on the smoothed frame: its peak sigma is not comparable with that of a normal detection. A streak found this way in only one frame needs no peak sigma, so look at it before relying on it. Anomalies on such a streak's path become part of it, as on any streak.

`report-data.json` contains the included findings, their labels and card anchors, pixel/sky positions, and observed frame numbers; a streak finding with detections from the faint-streak search also gives their number (`faintSearchDetections`). Labels are local to this report, not permanent identities across runs. Optional groups left out of the report are also left out of this export. The footer records application/engine versions, export time and report preparation time.

**Detection Stage Timings**, under Diagnostics, shows the elapsed time and share of engine time for each major detection step. Faint streak fragment assembly is indented under tracking: its time is already included in the tracking total. **Faint streak search** is a step of its own; the **Faint Streak Search** table below it gives the smoothing width and how many streak-shaped objects the search found, how many the star mask removed, how many were the same trail as a normal streak, and how many ended in streaks. Parallel steps show elapsed time, not the sum of worker times. Steps that were switched off are omitted. Image loading, Auto-Tune and report generation are outside the engine total.

![Detection stage timings](docs/images/manual/report-diagnostics.png)

Hot pixels, warm pixels and dust that the calibration left stay at one place on the camera, while registration moves them with the dither and the drift; in the registered frames they look like faint movers, repeats at one spot or common motion. Before tracking, SpacePixels sets aside detections that stay at one camera position in at least three frames while the frames moved, and shows them under **Camera-Fixed Groups** in the collapsed **Likely Artifacts** group near the end of the report (IDs FC1, FC2 and so on), so they become no tracks, anomalies or rescue candidates. How each frame moved is measured from its registration fill, so frames without fill are not checked. A slow asteroid can also stay at one camera position for several frames when the frames moved little; a group whose positions follow a straight path on the sky much better than on the camera is therefore kept for tracking. The switch is **Reject Camera-Fixed Sources** on the Track Linking page (on by default).

Common-motion filtering runs after the main tracks, streaks and anomalies, before local rescue and activity clustering. It sets aside separated compact sources with matching displacement and keeps their observations available under **Common Motion** in **Likely Artifacts**, after the camera-fixed groups. Ambiguous associations are kept for further review. **Reject Common Motion** has its own switch; turning off **Enable Residual Transient Analysis** skips local rescue and activity clustering but does not turn off common-motion filtering.

Local rescue repeats require at least three detections. This counts detections rather than distinct frames: a proximity cluster can include several detections from one frame. The findings remain weak candidates for visual review.

In Variable Stars, **Frames excluded: spatial residuals** counts frames omitted from photometry because a region of the field retains a brightness offset relative to the centre after ensemble correction. The count appears in the session summary when nonzero and in the detailed readiness diagnostics. Per-frame reasons remain in the table and CSV. These photometry exclusions do not remove frames from moving-object detection.

The detailed readiness diagnostics also show the **Comparison-star fit**: the frame corrections (a transparency offset and a brightness gradient across the field) are fitted to the comparison stars in repeated rounds that down-weight variable stars, until the correction changes by less than 0.00001 mag between rounds. It reads *Finished after 6 rounds*, for example. When the fit, or a fit for one of the comparison apertures, reaches the limit of 15 rounds, the line is highlighted with the last change. The fit then keeps its last result; on the reference data its last change was at most 0.0003 mag. The verdict does not change.

With the sky catalogue, the Overview also gives the **Field depth**: how faint the detection reached in the median frame, as a Gaia G magnitude. In four small patches of the field, away from large galaxies and nebulae, the Gaia stars are matched with the stars found there, and the depth is the magnitude where the share found falls to half of the share among the brighter stars. It is measured with the settings of the run and estimates stationary point-source depth; it does not guarantee that a moving, trailed or variable object of that magnitude will be recovered. **Quality Control: Field Depth** in the Diagnostics shows it frame by frame: clouds, haze, a bright sky or poor focus show up as frames that go less deep. Gaia G is close to a clear or luminance filter; with other filters, compare frames rather than the number itself.

### Dither & sensor drift diagnostics

When sensor drift or dithering is measured across the session, the **Dither & Sensor Drift Diagnostics** panel appears immediately after the Overview (and in the **Jump to** bar as **Dither & drift**). It shows how the image frame drifted across the session:

- **Drift Trajectory Map**: traces the frame translation over time (blue for the beginning of the sequence, transitioning to red at the end).
- **4-Corners Sampled Time-Lapse**: an animated GIF sampling the image corners across representative frames.
- **Per-frame coordinates**: the exact pixel displacement for each frame.

Sensor dust and uncalibrated hot pixels stay fixed on the camera sensor, so in registered frames they appear to move along this exact drift trajectory. Checking this section first allows you to quickly recognize false moving-object patterns before reviewing candidate detections.

### Registration check

The **Registration Check** panel follows (**Registration** in the **Jump to** bar, marked when something is flagged). It shows how far the stars move between the aligned frames, in star widths (FWHM): over the whole frame, and as a 4 × 4 map of the frame's zones, with the zones above the limit in red and a dash where a zone has too few stars. When zones are flagged, a box names the areas to exclude, with their pixel ranges; the **⚠ Registration** button above the frame list in the main window adds them. When the whole star field moves, the box says the frames were not aligned on the stars. Frames left out for a jump are listed with the other rejected frames.

### Transparency check

The **Transparency Check** panel follows the Registration Check (**Transparency** in the **Jump to** bar, with the number of flagged frames). It shows how much starlight each kept frame lost against the session's clearest frames, as one bar per frame, from the brightness of the same stars. A frame that lost more than 1 mag (or in which too few stars were found) is flagged in red, and a box lists those frames: clouds or haze passed. They are kept. The faint-mover search allows for them, but the other stages treat every frame alike, so faint stars and galaxies that change brightness between those frames and the others can show as detections. Check detections in or next to those frames, or reject the frames if they are many. Before the frames are left out, consider that a block of rejected frames splits the night and shortens what the faint-mover search can use.

### A moving object

![A moving target track](docs/images/manual/report-track.png)

Each object has a card with its times, speed and direction, and:

- **Object Centric**: an animation that follows the object (the stars move);
- **Star Centric**: an animation of the field (the object moves), with the object marked by two ticks, from the left and from above, which leave it clear;
- **Track Shape Map**: the positions of each frame;
- **Download animation**: clean star-centric animated GIFs without overlays (no highlight circle or frame label) available in **Narrow** (the star-centric crop) and **Wide** (twice that field, with at least 400 source pixels per side where the frame permits). Wide keeps the complete track and scales the picture proportionally to at most 1000 pixels per side;
- **Evidence**: the kept frames over the object's path (up to 40, spread evenly) three ways, side by side: stacked on the stars, where a moving object smears out or disappears; stacked along its motion, where it becomes a point while the stars trail; and along its motion with the static sky (each pixel's median over the frames) subtracted, where only the object is left. The third is left out, with the reason, when the object moves less than four star widths over the frames. Each stack leaves out every pixel's highest and lowest value, so cosmic-ray hits do not show, and the caption gives the object's signal-to-noise ratio along the motion;
- **Pixel Evolution**: the object in every frame, so you can check that it is the same object each time;
- **Light curve**: the object's relative brightness in every frame, with **Single frames**, **Bins of 2** or **Bins of 4** to choose, and its CSV (see [Light curves of moving objects](#light-curves-of-moving-objects));
- the sky position and the identification buttons (see [Identifying objects](#5-identifying-objects)).

Consistent position changes and a similar image profile across several frames support a real track. Jumps, changing shapes and isolated appearances deserve closer inspection, although seeing, faint signal and masked stars can also interrupt a real object’s detections.

Track duration covers the observing span from the start of the first exposure to the end of the last. Mean speed and identification epochs use exposure midpoints, corresponding to the measured centroids. Track animations share one brightness stretch across their frames, discovered from the frames' sky medians and noise levels. With **Even Out Animation Frames** on (Detection Settings → Report, on by default), each frame of an animation is first shown against its own sky, so a frame with brighter sky (moonlight, twilight, haze, a changing gradient) does not turn grey and one with darker sky does not turn black. A frame that lost starlight to cloud, as the [Transparency Check](#transparency-check) measured it, is also brightened by that loss, at most four times (1.5 mag), so stars and the moving object keep their brightness; it looks grainier, because its noise is brightened too. Frames brightened 1.5 times or more say so in their label, for example *cloud, brightened ×2.1*. This applies to every animation and comparison of the report: tracks, streaks, anomalies, slow movers, local rescue, activity clusters, common motion, faint movers (also in their review viewer) and the Unclassified Transient Inspector. Real changes of the object stay visible, because all frames keep one stretch. It changes only the pictures, never a measurement; turn it off to see the frames as recorded. Anomaly context uses the nearest kept frames before and after the event, with one shared stretch and visible frame/time labels. Slow-mover and residual animations also skip frames rejected by detection quality control.

On plate-solved crops, hovering shows a small red N/E marker for north and east. The field of view and centre coordinates remain available in the image's tooltip.

An ordinary track and a Local Rescue candidate can show reciprocal **Possible track continuation (review)** links. Each rescue centroid must agree with the measured track interpolated at that exposure's midpoint, within the displayed review tolerance, and its displacement must also agree. The comparison uses separate original frames and never extrapolates past the track's measured span. RMS, maximum separation and displacement difference are shown. Multiple plausible tracks stay linked; the findings, frame assignments and original animations remain separate. A nearby crossing or a short two-frame repeat still needs manual review.

### A single-frame anomaly

**Anomaly A1**, A2 and so on are single-frame event candidates whose cause is unconfirmed. They are numbered most interesting first: by the integrated sigma, the signal-to-noise of the whole footprint, times the square root of the footprint's length in pixels. Bright compact flashes come first as before, and long thin lines and worms, such as cosmic-ray tracks and faint trails, rank beside them instead of far below, while faint noise blobs stay low. Ties go to the higher peak sigma, then the larger footprint. The viewers use the same numbers. When the report shows only some of them, it shows the first ones.

When there are more than eight anomalies, or when some have no card, a **mosaic** at the top of the section shows the first 40 (eight across, five down): each tile is centred on its event in its own frame, labelled with its ID and frame number, and stretched on its own. Click a tile to go to its card. The mosaic is also saved as `anomalies/anomaly_mosaic.png`.

Each card gives the frame, UTC exposure start and end, exposure length and position (including RA/Dec when plate-solved). The exposure length is not a measurement of how long the flash lasted.

Some cards carry a green badge such as **Likely part of T1**. The badge appears when three things hold:

- the moving-object track has no detection in the event's frame;
- the track's motion puts its object at the event's position;
- the event has the size and brightness of the track's detections.

The note under the title gives the distance from the predicted position. Such an event is most likely the track's object, detected in that frame but not linked to the track. The badge and the track name lead to the track's card. Slow-mover cards use the more cautious **Track overlap: T3**: a track near a stack footprint can be a crossing or a different nearby source. When available, the note compares actual aperture centroids and track detections on common original frames, with RMS/maximum separation. Repeated frame identities or conflicting capture times are excluded explicitly. Both findings remain visible; overlap alone does not establish identity.

Expand **Original-frame centroid drift (inspection)** on a slow-mover card to inspect supported positions, fitted drift in px/min, displacement over the supported span, fit residual, correlation and covered session span. The fit uses recorded capture timestamps; it is a descriptive trend rather than an exposure-midpoint astrometric velocity or motion confirmation. A star, seeing or registration trend inside the footprint can dominate the positions. Missing, repeated or decreasing timestamps, too few supported frames, or undefined correlation are shown explicitly. **Download positions CSV** exports one row per supported centroid in `slow_movers/slow_mover_<number>_positions.csv`, using one-based original and retained frame numbers, capture milliseconds (blank when unknown), X/Y pixels and aperture SNR. These measurements do not change detection gates or remove duplicate findings.

Compare **Before / Event / After** side by side, or use the **Blink comparison** GIF, which can also be opened and shared separately. Images are shown at their native pixel size or smaller; a wide screen does not enlarge the crops, and narrow layouts shrink or wrap them. The circle marks the same position in every image, with the event highlighted in gold. All three images use the event's brightness stretch. The neighbouring images are the nearest frames kept by quality control; their numbers and times show any gaps. Missing neighbours are labelled explicitly.

**Why it was retained** describes the detection check in plain language: a strong peak signal, or a strong combined signal across the detected pixels. Hover for an explanation. These describe detection strength, not the physical cause. Open **Detection details** for the source filename, peak and integrated sigma, flux, pixel count, elongation, footprint and star-mask overlap.

With a plate solution, observing location and exposure timing, **Check satellites** searches SatChecker around the event position over the whole exposure. Keep SpacePixels running to display and save the results inside the report, or use **Open SatChecker response** for the raw reply. Results are possible associations: a predicted passage does not confirm a satellite flash, and no match does not rule one out. When required metadata is missing, the card explains what is needed.

### Maps

![Global trajectory map](docs/images/manual/report-map.png)

The **Map of All Detections** draws every result over the whole field, with its label (T1, ST2, A3…) and one colour per kind, counted in the legend above it. Here the long lines are satellite trails, and the magenta circles single-frame anomalies; faint movers are dashed lines along their fitted paths. With the sky catalogue, the map also names the well-known deep-sky objects, the bright named stars and the brightest named variable stars of the field, as in the session picture. The map category buttons hide or show each type of finding; click a label or marker to open its card. **Catalogue** toggles the known sky objects, while **Variable-star candidate** toggles measured candidates. The full-size PNG remains available. The **Time Maps** below it show every detection that was not a star, coloured by time, which is useful to see where the noise is.

### Unclassified Transient Inspector

![Unclassified Transient Inspector](docs/images/manual/report-inspector.png)

Everything that was detected but did not become a result is shown here, coloured from blue (early frames) to red (late frames). Click a circle to see a short animation of that spot (two frames before and after the detection) and its measurements. This is where you look when you expect an object that the report did not find. Filter by frame and minimum peak sigma, focus a marker, and use the left/right arrow keys to move through visible detections.

### Light curves and exports

Candidate light curves have **Zoom in**, **Zoom out** and **Reset** controls; drag a zoomed chart to pan. Up to three nearby constant comparison stars of similar brightness (C1–C3) are plotted vertically offset in distinct colours, paired with a colour-matched **Comparison neighbourhood** crop of the stack showing the candidate and each plotted comparison star in place (click to open full size). Error bars show the engine's estimated sky-noise uncertainty. Registration interpolates the frames, so neighbouring pixels share noise. The engine measures how much noisier this makes an aperture on blank sky in every frame, and the error bars include that. On the reference sessions the errors are 1.1 to 2.9 times what independent pixels would give. They remain a lower bound rather than the total uncertainty, because the star's own photon noise and the atmosphere are not included. The readiness diagnostics show the **Sky-noise factor** of the main aperture, and `photometry_frames.csv` gives each frame's factor in a final `sky_noise_factor` column. Faint stars are often measured in a smaller aperture than the main one, because it gives them less scatter; the light curve and its error bars both come from that aperture, which the card's **Measuring aperture** box names (for example 1.0× FWHM) with its radius in pixels. The radius follows each frame's measured FWHM, so it is given as a range. The **Readiness Checks** panel lists the aperture chosen for each brightness range. Brightest/faintest cutouts match their local sky backgrounds on one shared contrast scale. The faintest image is scaled by the ensemble zero-point difference to match the brightest frame's transparency, so the pictures compare the corrected brightness change. Seeing can still change star shapes. This display adjustment leaves measurements and light curves unchanged; the caption says when a transparency correction is unavailable.

The **Variable candidates across the field** picture circles every reported candidate on the stack of the session picture: blue for high confidence, orange for possible. Labels prefer a VSX name, then a proper name or release-qualified Gaia designation (such as `Gaia DR3` or `Gaia DR4`) from the general star catalogue, with the V number as fallback. Hover for the V number to find its table row or card. Click the picture to open a full-size image with compact differential light curves beside the stars. The curves have a lightly translucent background, no axes, tick labels or grid, and just one **Δmag** number: the observed variation in mag, as in the table. Brighter is up. Each curve has its own magnitude scale, so compare the numbers rather than their visual heights. Flagged or missing measurements leave gaps. The image works offline and includes candidates beyond the configured detailed-card limit.

The stars CSV includes the V label, sky coordinates, VSX matches and nearest-match separation. Candidate light curves also include the V label. Both include `aperture_fwhm_factor`, the measuring aperture in units of the FWHM; a light curve's `delta_mag` and `mag_error` come from that aperture. The Per-Frame Measurements table and `photometry_frames.csv` count each frame's flagged measurements by reason, including bad flux and contamination (a star shape spoiled by a hot pixel, cosmic ray or faint passing object). They count measurements, not stars, and one measurement can carry several flags. CSVs and the HTML are published only after their writes finish successfully.

Catalogue searches distinguish matches, valid searches with no match, and failures. **Retry lookup** retries a failure; **Refresh lookup** requests fresh data even when a result was saved earlier. Batch counts refer only to the candidates requested by that batch. Successful lookup results are saved into the report when its folder is writable.

### Night & Equipment

![Night & Equipment](docs/images/manual/report-night-equipment.png)

What the frames say about the night and your equipment. SpacePixels measures up to 2,000 isolated stars of the master star map in every kept frame: their size, shape, brightness and how lopsided they are. Each part ends with a reading in plain words. The **Seeing** card in the Overview links here.

- **The night**: three charts through the session.
  - **Star size near the centre** (the seeing), with the focuser or air temperature when the FITS headers have it. Stars that grow steadily usually mean the focus drifted as the temperature fell.
  - **Star brightness against the clearest frame**: haze and thin cloud show as dips. A target that sinks lower also dims a little.
  - **Sky brightness** in magnitudes per square arcsecond, like a sky quality meter, calibrated with the Gaia stars of each frame. It needs the sky catalogue and linear frames, and it assumes calibrated frames: a camera offset (bias or pedestal) left in the frames, or a background removed during processing, gives a wrong value.
- **The setup**: the pixel scale, the field of view and the camera angle from the plate solution; the focal length (from the pixel size in the FITS header), compared with the header's focal length; the sampling (how many pixels a star covers); and the brightness range from the saturation limit down to the field depth. With a reducer or flattener the focal length depends on its distance to the camera, so a different value between sessions with the same equipment means the spacing changed.
- **The optics**: three maps of the field, in the orientation of the report's pictures.
  - **Star size against the centre**: larger stars in all corners can suggest field curvature (or a flattener at the wrong distance); larger stars on one side can suggest tilt, uneven focus or a sagging focuser.
  - **Star shapes**: each line's tooltip gives the measured stretch in that region after removing the shared stretch (tracking, guiding, wind or a shared optical effect). The caption distinguishes the shared stretch, the average radial or tangential component in the outer field, and the largest measured local stretch. Local distortions can cancel in the average. A radial or tangential pattern can suggest reducer or flattener spacing, among other causes.
  - **Coma**: each arrow or dot's tooltip gives the measured light-to-core offset in that region, in pixels and as a percentage of the session's reference star size near the field centre. The caption separately reports the fitted centre offset, radial change towards the corners and largest measured local offset. A small or statistically unresolved radial pattern does not rule out larger local offsets. A resolved radial pattern can be consistent with coma or lateral colour. A fitted zero-offset point away from the centre (a white cross) can suggest a collimation issue on a reflector.
  - Frames taken on the other side of the pier are turned back by 180°, since tilt and coma belong to the camera.
- **Flat-field check**: the star brightness against Gaia across the field, and the sky background. Stars dimmer in the corners mean vignetting that the flats did not remove; brighter corners mean flats that over-correct. A sky that is brighter towards one side is a gradient from light pollution, the Moon or twilight.

These readings are diagnostic patterns, not a unique diagnosis of a focus, tracking or optical problem. The brightness range describes saturation and detection depth; the Variable Stars readiness verdict remains authoritative for differential photometry. Sky brightness and Gaia-based flat-field readings require a measurable, acceptable linearity slope; inconclusive calibration is not treated as a pass. Field depth uses a ≥ sign when the catalogue sample ends before completeness falls.

The measurement takes a few seconds. Without a plate solution the sizes are in pixels (or in arcseconds from the focal length and pixel size in the FITS header), and without the sky catalogue the sky brightness and the star brightness map are left out.

---

Iteration reports analyse overlapping frame selections. Their counts must not be added: the same object may be found in several iterations. Compare positions and timestamps in the individual reports.

## 5. Identifying objects

When one frame is plate-solved, every track card shows the sky position and buttons to identify the object:

- **Render SkyBoT Results Here** / **Render SkyBoT Wide Cone Here** and **Search SkyBoT** (three search radii): known asteroids and comets around the position, from the IMCCE SkyBoT service. The **Here** buttons render SkyBoT's JSON results inside the report; the links beside them open SkyBoT's plain-text reply in a new tab.
- **Render JPL Results Here**: the JPL Small-Body Identification service for the exact field of the object.
- **Render JPL NEO Recovery Results Here**: a wider JPL search for fast near-Earth objects, which JPL's exact search can miss.
- **Compare track with satellites** (on streak tracks): searches the actual exposures, then compares the saved streak measurements with the predicted paths of the returned satellites.
- **Stellarium Web** and **Stellarium Local**: the sky at that time and place, for context (see [Annex: Local Stellarium integration](#annex-local-stellarium-integration)).

The buttons that say **Here** show the answer inside the report. They need SpacePixels to be running (it fetches the answer for the report), and the answer is saved into the report, so it is still there when you open the report later, also without SpacePixels. The other buttons open the service in your browser. JPL can take up to a minute to answer.

The satellite comparison shows distances in arcseconds and approximate image pixels, the independent exposures covered, direction differences and predicted versus centroid-based speed. Expand a candidate to see the observed centroids over its predicted exposure paths, per-exposure distances and the source and epoch of its orbital data. Every exposure has equal weight, however many fragments it contains. The centroid's time within a long exposure is unknown, so its speed is an estimate with an exposure-limited range. Missing trail sections do not have to fill the predicted path.

The closest returned fit supports an association; it does not confirm identity or give a confidence percentage. Search failures, incomplete predictions and sampling limits are shown explicitly. No returned candidate does not rule out a satellite. The comparison records coordinate assumptions, unknown observer height and the UTC/UT1 timing approximation, which matters particularly for fast satellites. It stops rather than transforming explicitly unsupported coordinate frames. **Cancel comparison** stops an active request; **Refresh lookup** retrieves new predictions. A comparison is limited to 16 search exposures, 12 returned candidates, 48 provider requests and five minutes, with any limit made visible. Two comparisons can run at once.

New reports save the measurements and observing location used by the comparison and cache the provider responses and results together, so reopening them uses their own coordinates and timing. Older reports retain their existing candidate-search buttons. **Open midpoint candidate search (raw JSON)** is a separate short search for inspection, not the full motion comparison. Historical orbit coverage varies by object; even an old observation can return candidates, and their trajectories still need to be checked.

![Satellite motion comparison for a streak track](docs/images/manual/satellite-track-comparison.png)

In this satellite comparison from a real session, **Compare track with satellites** evaluates candidates from SatChecker against streak track ST2, a trail across six exposures. The candidate table ranks **USA 65** (NORAD 20929) first, with a typical path distance of 4.44″ (2.9 px), a motion direction difference of only 0.01°, and a predicted speed (15.03 ″/s) that matches the measured centroid speed (15.05 ″/s); the only other candidate misses by more than 120,000″. Expanding the candidate displays the trajectory overlay—predicted exposure paths as coloured lines and observed centroids as white-rimmed dots—along with per-exposure distances and the orbital data used, showing how closely the candidate follows the streak in all six exposures. This supports the association; it does not prove the identity. The overlay lies as your frames do, using the plate solution at the track, with a small N/E compass, so it compares directly with the pictures. If the frames are mirrored compared with how the sky looks by eye, through the telescope's optics or the way they were stored, a note under the overlay says so. Reports written before this have no record of the orientation, and their overlay stays north up.

![JPL identifies the track](docs/images/manual/report-identify.png)

In this identification example, **Render JPL Results Here** identifies track T1 as the asteroid **4767 Sutoku**, magnitude 17.7, 12″ from the measured track position. Look at the **distance from center** and the **visual magnitude** to decide which entry is your object: the right one is close to the track position (within a few pixels of your image scale) and bright enough for your setup.

For fast near-Earth objects, use **Render JPL NEO Recovery Results Here** as well:

![JPL identifies Apophis](docs/images/manual/apophis-jpl.png)

In this session (see [the example below](#a-faint-near-earth-asteroid-among-satellite-trails)), the exact-field search found only a magnitude 24 object 39″ away, which is not the detection, while the **NEO Recovery** search lists **99942 Apophis** 1.4″ from the track, at magnitude 15.6.

For exact results, set your observing site on the **Astrometry Config** tab (or keep it in the FITS headers). Without a site, the lookups use the centre of the Earth, which may be adequate for a broad main-belt search but is less accurate than the observing location, especially for nearby objects.

---

## 6. Examples from real sessions

### Asteroids in a wide field

The session of [section 3](#3-workflow-find-moving-objects-in-a-session): 33 frames of 2 minutes with a 61-megapixel camera, plate-solved in the FITS headers. In one run, SpacePixels found three moving objects, and the JPL buttons identified all three. These track numbers belong to that run:

| Track | Object | Magnitude (V) |
|---|---|---|
| T1 | 4767 Sutoku | 17.7 |
| T2 | 611 Valeria | 14.3 |
| T3 | 194 Prokne | 13.3 |

Sutoku moved only 15 pixels in 77 minutes, yet it was linked through 25 frames. With **Known Asteroids and Comets** fetched and the experimental **Faint Movers** search enabled on the same session, the report's [Asteroids and comets](#known-asteroids-and-comets) section also matches five fainter catalogued asteroids around *V* 18.5–19.0 to faint-mover candidates **FM1**, **FM2**, **FM4**, **FM5** and **FM6** (see [Faint movers](#faint-movers-experimental)). The same report has the satellite trails as streak tracks. When a run finds this many objects, the summary appears before the report is written, and a noisy group can be left out:

![Detection summary, with the optional groups ticked for the report](docs/images/manual/ui-warning.png)

The picture shows the current report choices, including camera-fixed groups and variable stars. Untick **In report** beside an optional group to leave it out of that report; moving-object tracks stay included. These choices change the export, not the detections or settings.

### A comet, without plate solving

Comet C/2018 W2 (Africano), 18 frames of 30 seconds with a DSLR, without a plate solution. Quality control left out four frames (two of them blank), and the comet was found as a moving track through 14 frames over 2.6 hours, although it is a diffuse object, three times wider than the stars:

![Comet Africano](docs/images/manual/africano-track.jpg)

The object-centric animation of the report follows the comet:

![Comet Africano, object-centric animation](docs/images/manual/africano-object-centric.gif)

Without a plate solution this report still shows the moving track and animations, but has no sky coordinates or coordinate-based identification buttons. Plate-solve one frame to identify the object.

### A faint near-Earth asteroid among satellite trails

(99942) Apophis, 15 frames, plate-solved, with the observing site in the FITS headers. The field is crossed by several satellite trails, and Apophis is faint in each frame. This session was detected with the score-based tuner SpacePixels had until October 2026, at **High**; it found the satellite trails as streaks and Apophis as track T1, moving 2 pixels per minute. With today's Auto-Tune, use **Maximum** for this session: a deeper star mask at the lower profiles hides Apophis where it passes faint stars.

![Apophis](docs/images/manual/apophis-track.png)

The JPL NEO Recovery search then identified it (see [Identifying objects](#5-identifying-objects)). If a profile does not find an object you expect, try the next sensitivity profile before changing individual settings.

## 7. Other tools

### Preparing an observing session

Click **Prepare Frames…**, above **Import Aligned Frames…** in **1 Prepare**. It opens a separate window; a dataset does not need to be imported first. The fixed Siril options, and why each one is used, are explained in [Annex: Preparing data with Siril](#annex-preparing-data-with-siril).

![Preparing an observing session](docs/images/manual/ui-preparation.png)

1. **Check Siril.** Browse to the Siril installation folder, or select the `siril-cli` executable (`siril-cli.exe` on Windows). Siril 1.4.0 or newer is required. **Check** identifies the program and checks its version without processing images. Successful selections are saved as application preferences; opening the preparation window automatically checks a configured path. Use **Check** to repeat the check when needed.
2. **Choose inputs.** Select the light-exposure folder and any matching darks, flats, biases or dark-flats. After the lights folder is chosen, **Browse** for the other inputs opens in the folder that contains those lights, so the neighbouring calibration folders are listed. If an observation-session folder is selected, **Browse** opens there instead. A path already filled in stays the starting point when its own **Browse** button is used again. A calibration role accepts either a folder of exposures or an existing master FITS file. The optional session scan suggests input groups using the [folder-scanning rules below](#how-the-session-scan-finds-image-groups). Use the **Found** choices when several groups are listed, selecting one group per role and checking that calibration matches the chosen lights. Missing calibration roles remain omitted. Click **Inspect inputs**, then confirm the mapping. If a folder mixes different kinds of image, inspection asks before anything is copied. A clear majority, such as raw exposures beside one stacked FITS file, can be kept and the other files left out. When two groups are similarly sized, choose which group to keep. Cancel leaves the folder unchanged. The same question applies to lights, darks, flats, biases and dark-flats. A master selected as a single file is not questioned. Small exposure differences, such as 30.0–30.5 s, stay in one group. The excluded names remain in the readiness summary and in `preparation.json`.
3. **Choose camera interpretation.** Select **Monochrome**, **Colour (Bayer CFA)**, or **Already debayered RGB**. **Inspect inputs** reads the lights' Bayer cards (`BAYERPAT`, `ROWORDER`, `XBAYROFF`, `YBAYROFF`). When every FITS light names a pattern, it selects **Colour (Bayer CFA)**. When the camera is a Seestar, named in `CREATOR` or `INSTRUME`, it also selects that Seestar's preset. A choice you made yourself is never replaced. For CFA, **From file metadata (recommended)** uses the decoded file's Bayer information. Alternatively, search for a camera preset or choose **Custom** and review the Bayer pattern. Type part of the camera name; the list shows the matching models, the nominal pattern and the usual row order. Current CMOS cameras use top-down. The SBIG ST-2000XCM and STF-8300C presets are RGGB, top-down, as capture programs such as APT store their files; files from SBIG's own software are stored bottom-up and need **Custom**. Canon, Nikon and Sony RAW shortcuts still take both from the file. The **ZWO Seestar S30**, **S30 Pro**, **S50** and **S50 Pro** presets take the pattern and offsets from the file, which every Seestar writes, and supply the row order the files leave out: top-down. On the S30 Pro, the two green pixels of each 2 × 2 cell read alike from the first stored row, which confirms its GRBG read top-down. The other Seestar models are assumed to store their rows the same way. Presets supply nominal manufacturer patterns; capture software, cropping or flipping can change the correct interpretation for your files. Canon, Nikon and Sony RAW shortcuts use decoded metadata rather than a fixed pattern. **Show advanced de-bayer options** reveals row order and X/Y phase offsets. Row order affects which pixels Siril treats as red, green and blue; it is not just a display flip. If row-order metadata is missing, select the correct order explicitly here, or a camera preset that supplies it. Inspection says so for FITS lights and does not enable preparation until Top-down or Bottom-up is selected. Raw files are not blocked for a missing card, because Siril records their orientation during conversion. Collapsing advanced options keeps their values, which remain visible in the readiness summary. Unknown patterns are never assumed to be RGGB.
4. **Choose output and follow-up.** The output parent folder is optional: leave it blank to create the run folder inside the lights source folder, or select another existing folder. The readiness panel shows the effective destination. Optionally import the results automatically and create a separate reference stack. **Keep working files** is unchecked by default: copied inputs, converted frames and calibration masters are removed after processing. Enable it to retain those files for inspection. Final aligned frames, any requested stack, scripts, configuration, manifest and log are kept. After a successful automatic import, the preparation window closes and a message confirms that the new dataset is ready. If import is disabled, the completed output remains available in this window.
5. **Review and run.** The readiness panel stays visible beside the scrolling form and lists the effective choices, including omitted dark subtraction or uncalibrated flats. For colour lights it shows each Bayer value and where it comes from, for example *Bayer: GRBG (from the files)*, *Rows: top-down (ZWO Seestar S30 Pro preset; the files have no ROWORDER)* and *Bayer offsets: 0, 0 (none in the files)*. A preset or **Custom** value that differs from what the files say adds a red warning, such as *The files say GRBG; RGGB overrides them*; it does not block preparation. **Monochrome** is refused for FITS lights that carry a Bayer pattern. With the pattern taken from the files, every FITS light must name the same one. Confirm the recipe, then click **Prepare with Siril**. **Preview processing instructions** shows the generated recipe without running it.

If two input fields include the same image, **Inspect inputs** names the file and both fields. If both fields use the same folder, the message also names that folder. Correct the selections and click **Inspect inputs** again.

Preparation copies the inputs into a new `spacepixels_prepared_…` run folder. It normalizes legacy dotted observation times and quoted site coordinates on working FITS copies before Siril can discard them, and checks metadata preservation. Calibration subtracts the dark and replaces the pixels the dark shows as hot in every light, then divides by the flat; for a colour sensor the flat's colour channels are equalised first. [Calibrating the lights](#calibrating-the-lights) explains why: left in, hot pixels make Auto-Tune raise the minimum detection size until faint movers are cut. Final exposures use a single linear scale/offset for the whole sequence and a fixed RGB arithmetic mean; they are unsigned 16-bit monochrome FITS. The original images are unchanged. Plate solve the prepared frames before astrometric analysis: source WCS is not reused after registration.

Lights, darks, dark-flats, and flats that are calibrated with dark-flats use the same exposure grouping as ordinary import. The full range may differ by up to 2% of the shortest exposure, with a minimum tolerance of 0.1 s. This accepts small camera-reported variations, such as 30.0–30.5 s or a 30.3 s master dark beside 30.1 s lights, without changing the recorded exposure values. A dark must fall in the same group as the whole light range, and a dark-flat must fall in the same group as the whole flat range. Genuinely different exposure groups are rejected. Flat exposures may differ when no dark-flat is used, because the flat master is multiplicatively normalized. Dark optimization remains disabled.

Registration keeps a canvas the size of the reference frame, including the dark margins left when exposures shift or rotate: **current** framing in Siril. These margins remain at zero during conversion, including when an offset preserves negative image values. SpacePixels uses them to measure drift/dither and identify valid image coverage. Keep them when preparing data externally too; do not crop the sequence to its common overlap.

The progress dialog streams Siril output while scripts run, including file counts, stage messages and tool percentages. It shows elapsed time and how long ago output last arrived; you can select/copy the text and scroll back while processing continues. The displayed text is bounded; the full `preparation.log` stays on disk.

Each run gets a dated folder such as `spacepixels_prepared_20261028_201500`; a numbered suffix avoids collisions. The final input sequence is in `aligned/`; a requested reference stack is kept separately in `reference/`. The run folder also contains `preparation.log`, generated instructions, `siril.cfg` and `preparation.json` with source mappings, settings and outcome. These are local working records and can contain private paths or observing metadata. Failed/cancelled runs are marked accordingly; their logs and metadata remain, while working-file retention follows the checkbox. Siril may exclude exposures that cannot be registered. SpacePixels continues with the retained frames when at least three have valid source associations; the completion message reports the counts and the manifest lists exclusions. Failed or unvalidated output is never imported automatically. Cleanup removes only owned working trees after Siril has stopped, never the source files. Cancel stops the owned external processes before the processing slot is released; closing the preparation window also cancels its preparation and prevents automatic follow-up.

FITS, Siril and XISF conversions use one linear scale across the sequence, preserving ordinary negative values with a common offset and keeping registration margins at zero. For normalized values outside the accepted `[-0.5,1.5]` headroom, one dialog reports the range, counts, percentages and affected frames. **Clip extremes** limits only those values; **Preserve all values** keeps them with reduced 16-bit precision; **Cancel** leaves the original files unchanged. When most pixels are outside the headroom, the frames are probably on another scale: the dialog says so and puts **Preserve all values** first, as the default, because clipping would replace most of each image with one value. The selected transform and outlier counts are recorded in the output headers, and for floating-point frames `SPPFADU` records whether they were read as ADU. Trying another conversion policy creates a new directory and preserves earlier results.

For **PixInsight WBPP**, use ordinary **Import Aligned Frames…** on one compatible folder of individual calibrated **and registered** exposures, using FITS or supported XISF. A calibration-only intermediate still needs star registration. No PixInsight installation or separate import workflow is required.

#### How the session scan finds image groups

**Scan and suggest folders** uses folder names and image filename extensions to help fill the input roles. It does not read image pixels or camera metadata to decide which frames belong together.

- **Search area.** It examines the selected session folder and up to four folder levels below it, without following symbolic links. Every new scan clears the previous input mapping, including roles with no new match; an explicit output-folder selection is kept.
- **Role names.** Matching ignores case and treats spaces, hyphens and underscores as separators. Common role names can appear at the start or end of a folder name; compact filter labels and numbers are also recognized. Examples:

  | Role | Example folder names |
  |---|---|
  | Lights | `light`, `lights`, `light M13`, `andromeda_lights`, `lightB`, `light1` |
  | Darks | `dark`, `darks`, `dark 180s ISO800` |
  | Flats | `flat`, `flats`, `andromeda_flats`, `flatB` |
  | Biases | `bias`, `biases`, `offsets`, `session_bias` |
  | Dark-flats | `darkflats`, `dark-flat 0.1s`, `flatdarks` |

- **Nested groups.** A child folder inherits its parent's recognized role unless its own name specifies another role. For example, `camera/lights/Blue` and `camera/lights/Green` become two separate lights groups. Likewise, `flats/0.10` and `flats/0.15` become separate flat groups. Each group's count includes only image candidates directly inside that folder. Empty containers are skipped, and files from different folders are never merged.
- **Candidate files.** Recognized extensions include FITS (also compressed FITS), XISF, TIFF and supported RAW filename families such as CR2, CR3, CRW, NEF, ARW and DNG. Other files are ignored. Recognizing an extension does not guarantee that the external tool can decode the file.
- **Previous outputs.** Known processing folders are skipped, including `siril`, `_siril`, `iris`, registered/aligned/calibrated/processed folders, `reg`, and SpacePixels preparation/detection output folders. This also covers names such as `light-aligned` and `light-calibrated-pproc`.
- **Calibration masters.** Files named as masters, such as `master_bias.fit`, are offered as explicit FITS-file choices. A calibration folder containing a named master is not offered as a folder of exposures; manually selecting such a folder is also rejected during inspection. Master recognition uses filenames, so unfamiliar or unlabelled masters need your own verification.
- **Automatic selection.** Exactly one discovered exposure folder for a role is filled in automatically. Several groups remain unselected until you choose one through **Found**. A master always requires an explicit choice, even if it is the only result. Unrecognized target-only names such as `M81`, or groups beyond the search depth, can still be selected with **Browse…**.

The scan does not split images within one folder by filter, exposure, camera or target, and choosing `lightB` does not automatically choose `flatB`. Keep different groups in separate folders and confirm the calibration match yourself. **Inspect inputs** requires at least three lights, at least two exposures for each selected calibration folder, or one explicitly selected master FITS file. Camera interpretation, decoding and the later preparation checks remain necessary.

### Faint movers (experimental)

**Faint-mover search**, on the **Faint Movers (experimental)** page of Detection Settings and under **Analyses in This Run** on Overview, chooses which digital-tracking searches run: **Off**, **Point** (default), **Trailed**, or **Both**. Choose **Off** when you do not need digital tracking, since it adds run time. **Point** searches point-like movers up to about two star widths per exposure. **Trailed** searches objects that move by two to six star widths *during one exposure* (about five times slower). **Both** runs **Point** and then **Trailed** in the same detection run, sharing quality control, tracking and the other stages, and writes one report containing both sections. Known-object positions never seed the search, and Auto-Tune preserves its settings. **First pass compute** defaults to **Auto (recommended)** under **Astrometry Config → GPU acceleration**: if an OpenCL GPU is available, passes a one-time bit-identical parity self-test, and benchmarks more than 2× faster than your CPU, the faint-mover first pass automatically runs on the GPU (otherwise it stays on Java CPU). When a verified OpenCL graphics card is active, the search limit rises from 100,000 to 400,000 trial motions and shares the **Time limit (minutes)** budget.

When **Trailed** or **Both** is selected, the short-trail search builds a shared residual cube (automatically using 2 × 2 coarse binning on wide stars or very large frames to fit memory), searches an anisotropic polar grid matched to each trial's expected per-exposure trail length and orientation (on OpenCL GPU when verified, or parallel CPU), and refines every surviving peak on the full-resolution residual images. It needs positive exposure durations and does not use cloud correction (fast motions do not line up with static-source cloud residuals). Before the run, the settings page estimates the speed range, anisotropic trial count, shared-cube memory and expected time (showing both searches in **Both** mode); **Automatic fastest motion** caps the speed to the active trial budget, and the time limit may still stop a long run with partial coverage. In the HTML report, the **Faint movers** and **Trailed faint movers** sections appear directly after **Moving-Object Tracks**. Trailed candidates are numbered **FT1, FT2, …**, apart from the point-like **FM** ones, are drawn in orange on the maps, and are exported to `trailed_faint_movers/trailed_faint_movers.csv`. They carry a **Trailed faint mover** title and per-exposure trail-length badge, parallel flanking trail brackets on the source/residual blinks, line-filtered whole- and half-session stacks, and per-frame path/mask support evidence. Review these candidates independently.

The faint-mover search makes its own star mask from the median stack. A pixel can qualify as a star core against either the tile-wide sky or the local background. This helps on fields with uneven backgrounds. The mask reduces false paths caused by changing starlight and can weaken a real object while it passes a star. The [investigation archive](docs/research/README.md#faint-mover-star-mask) shows an example.

The search allows for clouds and haze. Each frame shows only part of the stars' light through thin cloud; subtracting the same median stack from every frame would leave faint stars and galaxies in the clear frames and take them out of the cloudy ones, which a slow path collects as a false mover. When the frames' transparency varies more than **Allow for clouds above** (0.22), the search measures each frame's transparency on the bright stars, subtracts the static sky scaled to it, and gives a cloudy frame less weight; a clear session runs as before. On a test night with a cloudy hour this took the candidates from 1,000 (the limit) to 4. Changing seeing is not corrected: the wings of bright stars can still leave slow candidates next to them.

Typical GPU gains depend on how much of the stage is coarse motion stacking versus CPU tile preparation: on an NVIDIA GeForce RTX 5060 Laptop GPU, raw coarse search throughput is roughly 25×–75× faster than multi-core CPU, giving about a **3×–14×** speedup on the full faint-mover stage for multi-frame / motion-heavy runs (for instance, cutting a 111-frame sequence from ~3.8 min to ~16 s), while large-sensor low-motion runs dominated by CPU tile preparation remain roughly comparable in stage wall time (~72–77 s on 60 MP frames).

**Search speed** sets how much cheaper the search's first pass, which tries every motion, may be. At **Fast**, the default, it adds 2 × 2 pixels when the star width is 3.5 px or more and consecutive frames while the fastest motion moves at most 0.65 FWHM across them. **Faster** does so from 2 px and across 1.3 FWHM, and **Normal** never. Every candidate is still scored and checked on all frames at full resolution, so the scores mean the same; a cheaper first pass can only miss candidates close to the limits. Below the settings, the page shows the active GPU/CPU compute status and estimates the time of each speed, from **Star Width (FWHM)** when Auto-Tune has set it, otherwise from the star width the last detection run measured (or from an assumed 2.5 px), and any cached GPU speedup. The report says which speed, compute path and OpenCL device ran.

| Setting | Meaning | Default |
|---|---|---|
| **Faint-mover search** | **Off**, **Point** (point-like movers up to ~2 star widths per exposure), **Trailed** (short trails, ~2–6 star widths per exposure), or **Both** (point then trailed in one run) | Point |
| **Slowest motion** | Rate in arcsec/min when WCS and timing are available; estimated before the run, with a floor of 2 FWHM/session | Rate corresponding to 2 FWHM/session |
| **Automatic fastest motion** | The run chooses the fastest motion: 2 star widths per median exposure, the fastest a mover still looks like a point. It lowers it to 90 % of the motion limit of the compute path in use (100,000 on the CPU, 400,000 on a verified GPU), until one search tile fits in a quarter of the memory, and until the search should finish within **Time limit**, judged by timing a sample of the search on your computer. The time limit never lowers it below **Fastest motion**. The page shows the speed it expects before the run; the report gives the speed searched and what set it. The window, the batch tool and the API behave the same. Untick to search up to **Fastest motion** | On |
| **Fastest motion** | Manual upper rate in arcsec/min with WCS, otherwise px/min (used when **Automatic fastest motion** is off or the frames have no exposure times, and the lowest speed the time limit may set); when it is not above the slowest rate, or needs over the active motion cap (100,000 CPU, 400,000 verified GPU), the run skips the search | Field equivalent of the saved 1 px/min default |
| **Minimum score** | Higher is stricter; an empirical score, not calibrated significance | 8 |
| **Reject few-frame candidates** (expert) | Rejects a candidate whose score comes from a few frames: no frame may add more than the path's typical frame plus three frame noises. A real faint mover is about equally faint in every frame; faint star tails shared by a run of frames, for example from wind or a mount movement, are not. The report counts these as *few frames* | On |
| **Allow for clouds above** (expert) | How much the frames' transparency may vary before the search allows for clouds: the standard deviation of the share of starlight each frame shows, over its median. Above it, the search scales the static sky to each frame and weights cloudy frames less, which removes the false slow candidates clouds leave on faint stars and galaxies and takes 1.2 to 2 times as long. Clear sessions measure below 0.05, hazy ones up to about 0.2; the report gives the session's value | 0.22 |
| **Search speed** | How much cheaper the first pass, which tries every motion, may be. **Normal** uses every pixel of every frame. **Fast** adds 2 × 2 pixels when stars are wide and consecutive frames close in time, where little signal is lost; it can miss about one candidate in 50–100 close to the limits. **Faster** adds them also for narrower stars and wider time steps and can miss more. Every candidate is still scored and checked on all frames at full resolution. The page estimates the time of each speed | Fast |
| **Time limit (minutes)** | Shared additional search-time budget for both CPU and OpenCL GPU, checked cooperatively; profiles store seconds. With **Automatic fastest motion** the run lowers the speed to fit it. For a manual **Fastest motion**, the page warns under **Time limit** and in the runtime estimate when the selected speed is likely to exceed it | 10 min |

**Motion on the sky**, below **Fastest motion**, draws the speeds on a crop of the session's middle kept frame, so you can compare them with real stars. **Fastest, first 5 frames** shows how far the fastest motion moves in each exposure (each dash is one exposure's trail) and between frames. **Fastest, whole session** shows how far it travels from the first frame to the last, and says when that is longer than the frame. **Slowest, whole session** shows how far the slowest motion travels over the whole session, with a circle one star width across where it starts and where it ends: a slower object stays too close to its own place to stand out from the static sky. The fastest motion is the automatic estimate, or your setting when **Automatic fastest motion** is off. **Trailed** shows the trailed search's range, and **Both** draws both searches' fastest motions in two colours. The first and last pictures run through empty sky between stars, in a crop with stars around them; the direction is arbitrary, since an unknown mover's direction is not known. The whole-session path may cross stars. Each caption gives the distances in arcseconds (with a WCS), pixels and star widths, and the scale of the picture. The pictures follow your changes at once; the frame is read once per session, in the background.

The page estimates additional time and memory from imported frame metadata, an assumed 2.5 px FWHM and the speed range. It is approximate: quality control, seeing and the computer change the actual work. Increasing the maximum speed roughly squares its cost. At least eight kept frames with usable capture times are required. Gaps over two hours separate sessions; only the session with the most kept frames is searched. Resource limits can skip a search, and the time limit can leave partial coverage. The report states the reason or the frames, speed range, searched pixels and completed tile count; an empty or partial search does not establish that the field contains no movers.

The report lists **FM1, FM2, …** separately from ordinary tracks, with reference position and time, motion, sky speed and position angle when WCS is available, whole/half-session scores, and stationary/camera-fixed comparisons. Missing evidence is shown as **N/A**. Each card has a 31 × 31 pixel PSF-filtered shift stack in score units and a source-frame blink at shared display levels. Finding navigation and the detection maps use the same FM identifiers. The session picture and the **Map of All Detections** draw each faint mover's fitted path as a dashed line from its first to its last fitted position, with a dot at each end; a solid line is a track, whose positions were detected one by one. The dashed path and exposure-midpoint markers are fitted positions, not independent detections. JSON and `faint_movers/faint_movers.csv` export the evidence and fitted coordinates at the original searched frame numbers. A point or trailed candidate scoring below 10 that matches no known object is marked **Weak signal**: it is close to the detection limit, so confirm it on another night before reporting it. The mark is only information. It hides nothing and blocks no export, and real asteroids often score between the minimum of 8 and 10. It also appears beside the score in **Asteroids & Comets**, in the `weak_signal` column of the CSV and among the command line's object flags.

Each card's review controls provide **Normal (report settings)**, **Strong asinh** and **Adjustable asinh** source displays. Normal is the default and uses the run's captured black/white stretch preferences; the enhancements use native source intensities rather than stretching an already clipped GIF. Strong uses sky −2σ / +6σ and asinh strength 5; Adjustable exposes both levels and the strength. The displayed levels stay fixed across that candidate's frames. The caption shows the levels and current clipping, so aggressive stretches can be judged alongside the noise and artifacts they reveal. **Zoom**, **Fitted path** and **Motion-centred** work on both source and residual views. Source/residual panning is linked, and zoom centres their viewports. Motion-centred uses the fitted path and bilinear resampling; the default keeps registered coordinates fixed. The frame slider and step buttons show the original frame number and exposure midpoint. Source and residual views share one frame index and the report's Pause/Step/Speed controls. A source GIF remains available for offline viewing without the interactive controls.

Below the review, **Evidence** shows the kept frames along the fitted path (up to 40, spread evenly) stacked on the stars, along the motion and along the motion with the static sky subtracted, as on a track's card (see [A moving object](#a-moving-object)): from the frames' own pixels, without the search's filtering, so it is a check that does not depend on the search. In the source blink and the review, two ticks from the left and from above mark the fitted position and leave the object clear.

When available, the adjacent **residual blink** uses JTransient's static-reference subtraction, local background/noise normalisation, clipping, masks and PSF filtering. It is processed evidence, not a second independent detection. Expand **First / second half stacks** to compare time-ordered halves on the same display scale as the whole stack. **Signal and mask support** shows actual rounded scoring-path samples and the centre-mask test; an unmasked centre does not establish a detection or a flux measurement. These samples precede the subpixel position refinement. Half scores are maxima within the central refinement area, with each half's support normalisation. JSON exports the sample evidence under `review.pathSamples`; four appended CSV columns contain its scoring x/y, centre-unmasked flag and processed residual signal. Unavailable evidence leaves these columns blank.

When the whole path fits in 256 × 256 pixels (over at most 128 frames, or a smaller area over more), the review shows one fixed rectangle around it. A longer path, such as a fast mover over a long session, is reviewed in a 71 × 71 pixel cutout that follows the fitted path from frame to frame, 35 pixels around the object: the stars then move and the object stays near the centre. Parts of a cutout outside the frame are black. Review pixels are bounded by a 64 MiB engine review budget prioritising stronger search peaks. The report has a separate 96 MiB native-pixel budget and loads interactive assets as their cards approach the viewport. Limits can omit review pixels while preserving a candidate and its scores; the card explains why. A partial search remains partial even if all of its retained candidates have complete review images. Keep the report folder together when copying it; the controls work without a network connection, and existing reports retain their original presentation.

Both motion controls show **arcsec/min** using the first usable field-centre WCS scale. Without WCS they use **px/min**; without usable session timing the minimum remains **FWHM/session**. The pre-run lower rate uses the largest imported session and an assumed 2.5 px FWHM, and is labelled as an estimate. The minimum cannot be set below 2 FWHM/session; legacy values outside the displayed bounds remain visible for correction. On a short session the slowest rate can be above the fastest; the setting stays valid, the page notes it under **Fastest motion**, and the run skips the search and says why in the report. The search also has a limit of 100,000 trial motions in its first pass. Their number grows with the square of the fastest rate and of the session's length, so on a long session a high fastest rate can exceed it; the page then warns under **Fastest motion** and in the estimate, and gives the highest rate that fits these frames (estimated from the imported frames; quality control usually keeps a slightly shorter span, which allows a little more). Above it, the run skips the search and the report says why. The profile still stores relative minimum displacement and a pixel-rate maximum, so changing display units or saving an unchanged rounded value preserves the exact setting. The completed report shows the actual retained-frame/seeing domain in pixel rates and its field-centre angular equivalent. Detailed settings pages share a compact input column, with Reset beside its input; visualization sliders sit below their number fields.

Saved **Known Asteroids & Comets** predictions from the same field are captured when the run starts. Every searched exposure midpoint is compared with the fitted path: each position must agree within two FWHM, and the fitted predicted motion within 0.1 px/min. All compatible names are retained. The overview and candidate details show the fitted-frame count, RMS, maximum separation and rate difference. These are positions evaluated from one model, unlike a track's separate measured centroids; agreement does not establish identity or confidence. Missing full-time prediction coverage and incomplete fetches are explicit. The report shows the saved fetch's magnitude limit; no match does not establish a new object. Detection starts no network fetch.

Compatible names appear as **Possible identification** (or explicitly ambiguous identifications), with JPL object-detail links, while the candidate remains **Unverified**. Each FM card also offers the same SkyBoT, JPL and Stellarium identification controls as a moving-object track, using the fitted reference position at its reference UTC epoch. These online position searches do not apply the saved catalogue fetch's magnitude limit; provider coverage can still be incomplete.

![Faint mover candidate FM1 with its saved-prediction identification and interactive review panels](docs/images/manual/report-faint-mover.png)

In the wide-field session of [section 6](#asteroids-in-a-wide-field) (stationary field depth *G* 17.7), the faint-mover search recovered five catalogued asteroids around magnitude 18.5 to 19.0 that were too faint to link as single-frame tracks. Above, **FM1** (whole-stack score 22.72; first and second half scores 16.38 and 15.75) agrees in position and motion across all 28 searched frames with the predicted path of asteroid **74326 (1998 UU37)** at predicted *V* 18.55 (path RMS 0.19 px, rate difference 0.0033 px/min). The synchronized source and residual panels (shown here with **Strong asinh**) and the whole-session and half-session shift stacks make the moving signal visible along the fitted path.

**Zoom** starts at **Fit**, which enlarges each crop to fill its panel; **2× Fit** and **4× Fit** enlarge that view further. **Native pixels (1:1)** displays one image pixel per CSS pixel in the source, residual and stack panels. The whole-session and half-session stacks contain only 31 × 31 pixels, so they appear small in Native pixels. Zoom changes the display scale, not the amount of surrounding sky captured in the cutouts.

In **Blink Selected** and **Preview Frame**, the **Faint movers** (FM) and **Trailed faint movers** (FT) layers of the side panel draw the last run's fitted paths and positions independently, only on frames included in the search. The overlays stay with that imported session and contain no image buffers. Use each layer's eye to inspect the unmarked pixels. These are experimental, unverified candidates: bright-star residuals can still survive, and the initial score calibration does not promise the same false-candidate rate in every dataset.

### Variable stars

Variable-star photometry is an optional analysis, on by default. Switch it off under **Analyses in This Run** on the Overview of Detection Settings, or on the Variable Stars page, if you do not need it. It measures the brightness of the field stars in every frame and reports stars that change. It needs at least 20 frames after quality control, and the original, unstretched (linear) frames.

SpacePixels uses JTransient's forced multi-aperture photometry. Its flux-error estimate includes the sky-background and finite-annulus terms discussed by [Howell (1989)](#annex-scientific-references-and-algorithms), with an empirical blank-sky correction for correlated noise. Relative frame transparency is fitted with the star-magnitude plus frame-zero-point model of inhomogeneous ensemble photometry ([Honeycutt 1992](#annex-scientific-references-and-algorithms)); Cauchy iteratively reweighted least squares and spatial transparency planes are JTransient extensions. Variability is evaluated using excess scatter and an adaptation of the [Stetson (1996)](#annex-scientific-references-and-algorithms) $J$ index over consecutive usable measurements, with a noise estimate from local magnitude neighbours, followed by consistency gates (aperture consistency, persistence, split-half stability, and systematic driver responses).

**Initial settings.** Keep the default 50 comparison stars nearest in brightness for the noise model, a 100-pixel radius for the separate nearby-star check, score threshold 7, minimum excess scatter 3× (global and local), amplitude noise factor 5, and persistence of 5 frames. The amplitude floors are 0.05 mag for Ready data and 0.10 mag for Limited data; both the global and local constant-star empirical-noise requirements apply. Auto-Tune preserves these choices. A lower amplitude floor, excess-scatter ratio, or score threshold can promote fainter or noisier candidates without adding a measurement or establishing that a change is real, so review the light curve, comparison stars and failed checks before lowering them.

The Variable Stars page keeps eight expert controls: score threshold, minimum amplitude, usable frames, time span and persistence, maximum stars measured, minimum star SNR and local comparison radius. The enable switch and two report controls remain visible without expert settings. Linearity and the other artifact-gate thresholds remain active in `DetectionConfig` and saved detection profiles, with their existing defaults and custom values, but have no GUI rows. Save and Revert preserve those values; Load Defaults resets them. **Review rules…** still shows consistency warnings and offers explicit alignment of the Limited amplitude floor. Minimum amplitude also feeds the peak-removal artifact check, so it requires a new analysis rather than merely filtering report cards.

The same 61-megapixel session with photometry switched on:

![Variable-star summary](docs/images/manual/variable-stars-summary.png)

The verdict **Ready** means the data passed the photometry readiness checks; it does not confirm that every reported candidate is astrophysical. In the pictured run, SpacePixels measured 53,914 stars, scored 43,843 of them and reported 46 high-confidence and 25 possible variable stars. A **Limited** or **Not ready** verdict says in plain words why, and for Not ready what could help (for example unstretched frames or a longer sequence).

**Star peaks removed before registration.** Some processing removes hot pixels before registration: it replaces a pixel that stands far above its neighbours with their level. When stars are only about two pixels wide, a star centred on a pixel looks just like a hot pixel and loses the light of its brightest pixel. After a dither, other stars are hit, so the light curves show brief fadings that last one pointing. SpacePixels compares those fadings with the star's own image in nearby pointings. When the lost light sits in the brightest pixel in far more fadings than brightenings, the session is affected. A readiness message then says so, and those measurements are shown as flagged points ("star peak removed before registration") and left out of the variability scores. The readiness diagnostics show the counts, and the Per-Frame Measurements table and `photometry_frames.csv` (final `peak_removed` column) count the flagged measurements per frame. This comes from a filter that judges every pixel against its neighbours, which hits sharp star peaks in every frame. Hot pixels taken from the master dark, as SpacePixels' Siril recipe does, are fixed positions: a star loses its peak only in a frame where the peak falls on one of them. On a 38-frame colour session the dark marked about 0.5% of the pixels.

Photometry looks for changes that last. A brightening or fading must persist for about five consecutive frames to be reported with high confidence; briefer dips and flares are at most possible. A deviation in a single frame is removed like a cosmic ray or hot pixel, and so are two such deviations on either side of a frame where the star could not be measured. Variation that repeats within three or four frames is not found.

The candidates are first listed in a table: tier, position, observed variation in this session, the shape of the change (faded, brightened, dipped and recovered…) and any failed check. When the sky catalogue was fetched before the detection, the **Known As** column shows a matched VSX variable name. Without a VSX match, it shows a nearby catalogue star's proper name or release-qualified Gaia designation when available, with the source and angular separation. This identifies a catalogue star without claiming it is a known variable. **Look up the N others in VSX** still includes these candidates; this needs SpacePixels running, and the results are saved into the report. A positive VSX result takes precedence; an empty or failed lookup keeps the catalogue star's name. The button counts the candidates still without a VSX match.

**Observed variation in this session** is the 95th minus the 5th percentile of the usable differential magnitudes over the measured time span. It is not a full-cycle amplitude. **Catalogue range** and **Catalogue amplitude** refer to the listed catalogue passbands; filter, phase and time coverage can make them differ from the session measurement. A small fraction of an orbital period can still contain a substantial eclipse.

Every matched candidate has a **Catalogue comparison** note. Expand it in the Known As table cell, or read the full note below the catalogue entry on a candidate card. It gives the usable measurement count, time span, largest gap, coverage of the catalogue period when available, and the session and catalogue passbands. It compares the observed variation with the catalogue amplitude or range. It also updates after **Check VSX Here** or **Look up the N others in VSX**, and saved lookup results restore it when the report is reopened offline.

An amber **review amplitude** note is a conservative screening prompt: the observed variation exceeds 1.5 times the catalogue amplitude, and the excess exceeds both 0.03 mag and three times the expected single-measurement scatter. This is not a formal amplitude significance test. Different filters, uncertain catalogue values and incomplete metadata limit the comparison; an unknown or mixed session filter prevents the amplitude screen. Smaller observed variations are not flagged merely for falling below the catalogue range. These notes do not affect detection confidence, checks, candidate order or CSV measurements.

**Review source metadata** identifies a source-verified catalogue discrepancy. The original VSX values remain visible alongside the publication and any unit conversion. Older saved catalogues still load; their shared passband and missing uncertainty metadata are identified as provisional. Fetching the sky catalogue again supplies the additional metadata when the service is available.

![The candidate table keeps fixed V numbers when presentation order changes; V32 has not yet been checked in VSX](docs/images/manual/variable-stars-table.png)

The same catalogue-star fallback appears on detailed candidate cards. Older saved sky catalogues remain usable; fetch the catalogue again to add Gaia identifiers, which older versions did not retain. The report and Astrometry tooltip explain when those identifiers are missing. General-star matches use the nearest star within 5 arcseconds, moved to the session date; candidates fainter than the fetched Gaia **Star Depth** may need a deeper catalogue. Fetch before detection and regenerate the report; an existing report does not update its static catalogue names. No catalogue lookup is performed automatically during report generation, and the names do not alter measured variation or confidence.

Each candidate then has a card with a one-line summary and its light curve, drawn above three constant stars of similar brightness for comparison; **Statistics** opens the detailed measures:

![A variable-star candidate, with the catalogue entry written into the report](docs/images/manual/variable-star-candidate.png)

When the sky catalogue of the session was fetched before the detection (see [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars)), the **Known As** column is filled when the report is written, for every candidate that is among the catalogue's VSX stars, with no button and no SpacePixels needed. The button then reads **Look up the N others in VSX** and looks up only the rest: the catalogue has the variables down to one magnitude fainter than its star depth, and the full VSX also has the fainter ones. Each candidate card then starts with what the catalogues say: its VSX name, the type in words (for example *EW, W UMa-type eclipsing binary*), the catalogued range and period, how much of the period the session covers (*This session spans 5.0 h, 77.2% of the catalogued period*), and the star's Gaia G magnitude and colour. These are catalogue values. SpacePixels measures instrumental differential magnitudes, without calibrating them to a catalogue passband.

Candidate V1 is already named from the catalogue: the high-amplitude δ Scuti star ASASSN-V J063632.76+064632.3, 0.2″ away, with a period of 2.5 hours. The light curve shows it rising and falling by 0.43 magnitudes within the 75 minutes of the session. **Check VSX Here** searches VSX for that position, asking Strasbourg and then the Harvard and IDIA copies when Strasbourg does not answer, and uses saved lookup results when available. A candidate without a VSX match may be a new variable, or a false one: check its light curve, the comparison stars and the cutouts before reporting it.


#### Candidate card limit and presentation order

Under **Detection Settings → Variable Stars → Report Presentation**, **Maximum Detailed Candidate Cards** controls how many candidates get full cards with charts and cutouts. The default is **40**; set **60** for a longer report. Values from 1 to 1,000 are allowed. Every candidate remains in the table, field maps and CSVs. This setting changes presentation, not how many stars are measured or classified.

**Candidate Presentation Order** always groups high-confidence stars before possible stars, then uses your choice:

| Order | Within each confidence tier |
|---|---|
| **Observed changes first** (default) | Up-and-down curves, dips and peaks first, then larger observed Δmag |
| **Shortest known period first** | Positive periods from saved VSX matches, shortest first; unknown periods follow known ones |
| **Largest observed variation first** | Larger observed Δmag first |
| **Variability significance** | How strongly the variability stands out, as in the earlier reports |

SpacePixels does not estimate a period from the session. Curve shape is a description of observed changes, not proof of periodicity. Missing catalogue periods do not lower confidence. The chosen order selects which candidates receive detailed cards. V numbers stay fixed across tables, cards, field maps, CSVs, saved lookup results and viewer overlays, so the first card need not be V1. The report states its order and card limit.

Changes apply to the next report. **Save** keeps these choices in the SpacePixels detection profile, **Revert** restores saved values, and **Load Defaults** restores 40 cards and Observed changes first. Older profiles load with those defaults; the usual backed-up migration offer adds the two presentation fields.

#### Following up an unmatched candidate

Every plate-solved candidate card has **Research this star**, with the search radius around its measured position:

- **Gaia DR3** searches the general star catalogue for identifiers and available brightness, colour, parallax and proper-motion information. It uses the coordinates, without the downloaded catalogue's magnitude limit.
- **Other catalogues — VizieR** searches published catalogues around the position, without restricting the search to VSX. A variable may already have been published elsewhere.
- **SIMBAD** searches names, object information and references to scientific papers.

These links open online in your browser, even if the session has no downloaded catalogue, and work with SpacePixels closed. They do not fill **Known As** or save external results into the report; **Check VSX Here** retains that separate role. Without a plate solution, the card explains that one is needed for coordinate searches.

Confirm that a result is the same star using separation, brightness and images. Nearby entries are possible associations; catalogue epochs and proper motion can affect their positions. **High confidence** means the candidate passed SpacePixels' checks, and an empty VSX result does not establish a new discovery.

The report's expandable **Following up an unmatched candidate** note describes the next steps: inspect measurements, uncertainties, comparison stars and image defects; seek additional nights and independent survey light curves (for example ASAS-SN or ZTF where available); and retain identifiers, coordinates/epoch, timing, filter and comparison-star details. A missing Gaia variability flag does not establish constancy. Before submitting a possible new variable, follow the [AAVSO VSX submission guidance](https://vsx.aavso.org/index.php?view=about.notice), including literature and archival-data checks. SpacePixels' exported instrumental/differential magnitudes are not automatically calibrated submission data.

### Blink Selected

![Blink, paused on comet Africano with its track shown](docs/images/manual/ui-blink.jpg)

Click **Blink All** to play every frame of the session as an animation, the classic way of hunting by eye. To blink only some frames, select three or more in the table first: the button then reads **Blink Selected** and plays those. **Blink ↗** in Preview Frame follows the same rule. The blink window opens at once and shows the progress while it reads the frames (**Cancel** or Esc stops it), then plays them. Above, it is paused at 100 % on comet Africano, with the track found by **Detect Moving Targets** (T1) and frame 11 left out of the loop:

- **The transport bar** above the image: **▶ Play / ❚❚ Pause** (Space), and **◀ ▶** (← →) to step through the frames of the loop one at a time, passing over the frames left out. Stepping back and forth between two frames is the surest way to confirm a faint mover. The image's top-left corner and the bar show the frame's place, for example *7 / 15 · +7:44*.
- **The timeline** places one tick per frame by its capture time, so gaps in the session show, labelled *↔ gap*. Frames left out of the loop have hollow ticks, and the frame shown a larger accent tick. Click a tick to show that frame.
- **Speed**: from 0.5 to 30 frames per second, with the time per frame beside it, also with the ↑ and ↓ keys while playing. While paused, ↑ and ↓ step back and forward through the frames, as in the list. SpacePixels remembers the speed.
- **Display stretch** (side panel): switch it off for a linear view, or on to use the function and parameters shared with the Image Stretch editor. Changes apply at once while blinking and in the other viewers. Switching it off keeps your settings for when you switch it on again.
- **Export GIF…** (G) in the toolbar pauses playback and dims the image: drag a rectangle on it, then click **Export GIF** in the bar over the image (or Ctrl+E, Command+E on macOS, or right-click inside the rectangle). The size in the bar is the exported screen pixels, including the display scale; the rectangle keeps its viewing size at any zoom. **Cancel (Esc)** returns to ordinary drag-to-pan.
- **Zoom**, directly above the image: Fit, 100 %, 200 % and 400 %, or scroll to zoom around the cursor and drag to pan. Double-click switches between fit and 100 %. The view stays on the same spot while the frames change.
- **Open in Preview ↗** pauses the blink and shows the frame in Preview Frame, to try the detection on it. Both windows stay open: **Blink ↗** in Preview Frame comes back on the frame it shows, without reading the frames again, and plays again if the blink was playing.
- **The frame list** on the left shows every frame with its time since the first one, and how many are in the loop; the frame on screen is highlighted. Where the interval to the previous frame is more than 1.5 times the usual one, a band says how long the gap was, for example *5 min 17 s gap*. Click a frame to pause and show it. While paused, untick a frame, or press S, to leave a cloudy or trailed frame out of the loop; it is greyed and struck through, and stepping passes over it, but clicking it still shows it. While playing, the ticks are greyed out: pause first, so you change the frame you meant. At least two frames stay in the loop.
- **Moving object tracks** (T, side panel) and **Streak tracks** (Shift+T) draw the latest run's or restored report's tracks, named as in the report (T1, T2… and ST1, ST2…): a faint line through the whole track, with a ring at the measured position in the frame shown. Available findings are shown by default.
- **Variable stars** (V, side panel) marks the variable-star candidates from the last **Detect Moving Targets** run with photometry enabled. Magenta rings and V1, V2… follow the report's numbering; solid rings mean high confidence and dashed rings mean possible. Names from the saved VSX catalogue are added when matched. Hover for the name, confidence and measured variation. This overlay also works without a plate solution or sky catalogue, using the measured star positions.
- **Catalog annotations** (A, side panel) labels the stars, deep-sky objects and variable stars of the field, once the sky catalogue is fetched, and the known asteroids and comets where they are at each frame's time, once those are fetched. **Align markers to corrected plate solution** (C) aligns them, and all coordinates, with the stars (see [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars) and [Known asteroids and comets](#known-asteroids-and-comets)).

**The side panel.** Blink, Preview Frame and Manual Transient Inspection have a panel on the right with what is drawn on the frame. Drag its left edge to make it wider, or hide it with the panel button at the end of the toolbar; both are remembered. Its sections fold with the arrow beside their titles:

- **Report findings** (R): the latest run's or restored report's findings, one row per layer with its count. The switch in the header shows or hides them all. **Variable stars** (V), **Faint movers**, **Moving object tracks** (T) and **Streak tracks** (Shift+T) have their own rows; **Other findings** unfolds into single streaks and anomalies (S, A), slow-mover candidates (DS), local rescue and activity (LR, LC), and camera-fixed and common-motion groups (FC, CM). The eye shows or hides a layer, and **Aa** its labels; while Other findings is hidden, its rows are disabled and keep their own choices. A row that has nothing to show says why, for example *none in report*.
- **Catalog annotations** (A): the known objects of the field, once fetched. The switch in the header shows them, and while it is off the rest of the section is disabled; the rows choose **Known stars**, **Known variables**, **Deep-sky objects** and **Known asteroids & comets**, each with its count on the frame shown. Inline sliders under **Known stars**, **Known variables** and **Known asteroids & comets** filter what is shown. **Align markers to corrected plate solution** (C) is here too.
- **Display stretch**: the switch, the function and its two parameters, each with a slider and a number field, shared with the Image Stretch editor. **Reset display** returns the parameters to the function's defaults. Two 16-bit histograms show the valid pixel values of the frame (leaving out the dark registration border): **Original (linear)** and **Stretched**, each with its minimum, maximum, median, mean and standard deviation, and the stretched view also gives the share of pixels clipped to black and white. **Open stretch editor…** opens the [full comparison workspace](#image-stretch) on the frame currently shown, leaving the viewer open.

The swatch beside each row looks like the marks it draws. Findings keep the colours of their report categories; catalogue objects are drawn in off-white, so a white diamond inside a magenta ring reads as a detected variable that is already catalogued. A known variable whose published period is at most twice the session is the same diamond in orange. The ⓘ on **Known variables** explains that colour; hover or click it. The choices are shared by all viewers, so a layer hidden in Preview Frame is hidden in Blink too, and they are remembered.

Import restores findings from the newest compatible completed report, including individual iterative passes. Blink and Preview Frame show its tracks, variable stars, faint-mover fits and **Other findings** by default. The latter includes single-frame streaks/anomalies, slow-mover references, local rescue/activity and artifact groups, using the report's labels and colours. Every finding with measured positions shows on every frame: vivid where it was measured in the frame shown, and faint in the other frames, where hovering over it names the frame of the session it was measured in. Variable-star candidates are vivid on every frame, since the star is in all of them, and a faint-mover candidate has a vivid ring on each searched frame. Dashed squares labelled **ref** are stack or report reference positions, not per-frame detections, and look the same on every frame. New reports store frame identities and full measured positions; older reports may only supply reference markers for tracks and omit variable-star hover details. The status names the restored report. Missing or incompatible report data does not prevent importing images. Restoring these layers does not rerun the full detection.

![Selecting a Blink GIF region around comet Africano](docs/images/manual/ui-blink-gif.png)

The exported GIF loops over the frames ticked in the frame list, in list order, using the current speed rounded to the nearest 10 ms (the GIF format's timing unit). It keeps the zoom, pan, stretch and enabled catalogue, track and variable-star overlays captured when export starts. The selection border, controls and cursor tooltip are omitted. GIF uses a limited colour palette, so colours may be quantized. **Cancel GIF export**, Esc, or closing Blink stops an unfinished export; an existing destination is replaced only after the new GIF is complete. The dashed rectangle above is the selection guide.

Below the frame: the frame number, file name, capture time and time since the first frame, and under the cursor the pixel position, its value and, on a plate-solved frame, RA and Dec. Esc closes the window when no selection or export is active. The frames stay in memory while the window is open (about 170 MB per 61-megapixel frame); if they would not fit, SpacePixels says so before reading them. So that a run never has to fit in memory beside them, the main window's commands wait until you close Blink.

### Preview Frame

![Preview Frame at 100 %, with its trial settings](docs/images/manual/ui-preview.png)

Runs the source detection on the selected frame with the current settings and shows what it picks up (double-clicking a frame in the main window's list does the same): green boxes around point sources, red lines along streaks. **◀ ▶** (← →) move to the other frames of the session, or type a frame number between them and press Enter; each frame is detected when you get to it, with the settings as they are then, and the **Raw detections** section says how many point sources and streaks it has. Use it to see what the detector picks up in a single frame. **Blink ↗** blinks the frames selected in the main window, or all frames when fewer than three are selected, starting on the frame shown. If a blink is already open, it comes to the front on that frame instead, and both windows stay open.

To try the per-frame settings on the frame itself, use **Detection Sigma**, **Grow Sigma (Hysteresis)** and **Min Detection Pixels** under **Trial parameters** in the side panel's **Raw detections** section:
- Click the arrows, or click into a field, type a value and press Enter; Esc discards a typed value. Enter, Esc or a click on the frame gives the keys back to the window.
- The frame is detected again a moment after the change.
- While the **Raw detections** switch (D) is off, the section is folded and these controls are disabled; they keep their values for when it is on again.
- These are trial values. A field that differs from the saved Detection Settings has an amber outline and shows the saved value under it, and the section's header says **Not saved**. **Save to settings** copies only the fields you edited to Detection Settings; changes made elsewhere to other fields are kept. Saved changes are unsaved on the Detection Settings tab until you use **Save** there. The usual rules keep paired thresholds in order.
- **Revert** returns to the saved values. Closing discards unsaved trials; reopening starts with the current Detection Settings.
- Text that is not a valid value is outlined in red, a note says what to enter, and the frame keeps the last valid value.
- While a job runs, the fields, Revert and Save to settings are locked, like the Detection Settings tab. An open Blink window does not lock them.

After a full detection, the side panel's **Moving object tracks** (T) and **Streak tracks** (Shift+T) draw that run's tracks as Blink does, and with variable-star photometry **Variable stars** (V) draws its candidates, with the same labels and hover details as Blink. They are the positions that run measured: changing the single-frame preview settings does not change them, and showing them detects nothing again. Run the full detection again to update them. A run that ends while Preview Frame is open makes its tracks available there at once.

Preview Frame shows the normal detection only; the faint-streak search runs in Detect Moving Targets.

#### Excluded areas

Some sensors leave parts of every frame unusable: a blurred edge, a bad or smeared column, a corner with stray light. Detection makes false findings there, many of them faint movers. Mark such parts as excluded areas, and detection leaves them out of every frame.

- In Preview Frame's side panel, open **Excluded areas** and click **Draw areas**, or right-click a frame in the main window and choose **Exclude Areas…**.
- Drag on the image to draw a rectangle; it shows in light, transparent red. Right-drag moves the image, and right-clicking an area removes it. The list removes one area (✕) or all of them, and gives each area's pixels.
- The frames move a little from one to the next, and a sensor defect moves with them. Blink the frames first to see how far it goes, and draw the area over all of it.
- The areas belong to the session: they are saved in its folder as `excluded_areas.json`, and Detect Moving Targets, Detect Iteratively, the command line and the API use them. Blink shows them too (layer **Excluded areas**).
- Nothing inside an area is detected or measured, in any frame, and objects within 3 px of one are left out. A track that passes through an area loses its detections there and can be too short to report. The report draws the areas in light red on its pictures, says how much of the frame detection used, and lists them in `report-data.json`.
- Quality control leaves the areas out too, so its verdicts match the next detection; changing the areas marks its result **Stale**.
- Preview Frame's own detection, **Test Star Mask** and **Manual Transient Inspection** leave them out as well, as a detection run does. After you draw an area, Preview finds the frame's sources again: what lay inside the area disappears. The star mask's stack is black inside the areas, as the run's stack is.
- Auto-Tune leaves them out too: its sample regions keep their places and measure without the areas, so a defect there no longer makes it choose stricter settings. After you change the areas, the Overview says that the run on show was measured with other areas; run Auto-Tune again.

**Areas from data-quality masks.** Survey pipelines publish a data-quality mask for each frame, which flags the pixels that cannot be trusted. SpacePixels reads the DECam Community Pipeline's masks (the `ood` files next to the `ooi` images in the NOIRLab archive) and turns them into excluded areas for the whole session:

- Download each frame's mask, the same detector as the frame, and put them in a folder called `dq_masks` next to the frames or up to three folders above them (for example the folder of the original `.fz` files, when the frames are its converted and aligned copies). Each mask is matched to its frame by exposure number and detector.
- At import (and at the end of `spacepixels-cli prepare`), after **Align with Siril** or of a session that is already aligned, SpacePixels places every frame's mask in the aligned frames and joins them. After its own alignment it uses the registration it recorded; otherwise it uses each mask's plate solution and the session's, so plate solve the session first.
- Two kinds of pixels count: the band of bad pixels at the chip edge, with 8 pixels more for the blurred edge, and saturated stars with their bleed trails, widened by one star width (the frames' `FWHM`, at least 3 pixels). The frames drift, so the edge strips grow by the drift. The pipeline has already smoothed over the bad pixels and columns inside the chip, and the masks of cosmic rays and other changing things are not used: they can mark the moving objects themselves.
- A message says how many frames had a mask and what was excluded. The derived areas are added to your own, which are kept, and are marked **mask** in the list.
- The masks are applied once. If you remove or change the derived areas, or remove all areas, a later import or detection does not bring them back. To derive them again, for example after plate solving a session whose masks could not be placed, use **Refresh from masks** in Preview Frame's **Excluded areas**. It replaces the areas taken from the masks and keeps the ones you drew. The button appears when the frames have a `dq_masks` folder.
- On a 115-frame test session with masks, the derived edge strips came within 15 pixels of the hand-drawn ones; in two unmasked sessions, the saturated areas held 4 to 40 times more false detections than the rest of the frame.

### Manual Transient Inspection

![Manual Transient Inspection with trial thresholds in the side panel and the captured master-mask settings above the comet frame](docs/images/manual/ui-inspection.png)

Runs the detection on all frames of the session (not only the selected ones) and shows, frame by frame, every detection left after the star mask: the candidates for moving objects, before they are linked into tracks. The three per-frame thresholds can be tried in the side panel's **Raw detections** section without rebuilding the master mask; only the frame on show is re-detected, and **Save to settings** copies the edited values. Edits to other per-frame extraction and filtering settings take effect when a frame is shown again. If the master settings change while the window is open, it says so and keeps the reference, including its jitter radius, until you reopen it. Useful to judge the noise, or to find a faint object by eye that did not form a track. Above, at 200 %, the comet is outlined using the current trial settings. The frames stay in memory until you close the window. After a full detection on the session, or when its report is restored, the side panel's **Report findings** shows that run's findings over these frames, as in Preview Frame and Blink.

Manual Transient Inspection uses the normal detection only; the faint-streak search runs in Detect Moving Targets.

Both windows work like the blink window: the same stretch as the Image Stretch editor, the same zoom (Fit, 100 %, 200 %, 400 %, scroll to zoom, drag to pan, double-click), and the same one-line status bar: the frame and its time since the first frame on the left, and on the right, under the cursor, the pixel position, on a plate-solved frame RA and Dec, and the value. The **Raw detections** switch (D) hides the markers to see the frame underneath. From 100 % zoom the detected pixels are tinted too. When there are too many detections on screen to tell apart, the markers are left out until you zoom in. Esc closes the window.

### Annotate: stars, deep-sky objects and variable stars

Viewer shortcuts apply while the image has keyboard focus. Each control's tooltip names its key, and **? Shortcuts** at the right of the status bar (or the **?** key) lists them all. **Tab** and **Shift+Tab** reach the viewer controls; Space operates a focused button or checkbox, and arrow keys edit a focused slider, number or list without changing frames. **Escape** from a control returns to the image; Escape on the image closes the viewer. Clicking the image also restores navigation. The previews' numeric fields use Enter to preview a typed value and Escape to discard unfinished text; Save to settings changes the session settings.

![Annotate at 100 %: the open cluster NGC 2236, Gaia stars and catalogued variables](docs/images/manual/ui-annotate.jpg)

Once one frame is plate-solved, **Fetch Sky Catalogue** in **2 Astrometry** downloads what is known in the field of your frames:

- **stars** from **Gaia DR3** (default, epoch J2016.0) or opt-in **Gaia DR4** (epoch J2017.5), chosen beside **Fetch Sky Catalogue** or on the **Astrometry Config** tab, down to the configured **Star Depth** (Gaia G magnitude 15 by default). For **Gaia DR3**, SpacePixels queries ESA Gaia first when an **ESA Gaia Archive Account** is configured, otherwise VizieR (CDS), the ESA Gaia archive, ARI Heidelberg (`/dr3_tap/sync`), and the VizieR Harvard and IDIA cone mirrors. For **Gaia DR4**, SpacePixels queries the ESA Gaia archive (reusing any configured ESA login) and then ARI Heidelberg (`/tap/sync`), never falling back across releases to DR3. If every provider for the requested release fails, any previous usable catalogue is kept and its release is reported; older saved catalogues load as Gaia DR3 at J2016.0;
- **galaxies, nebulae and clusters** from SIMBAD: the objects with a classic catalogue name (Messier, NGC, IC, Sharpless, Collinder, Barnard, LDN, LBN and others), galaxies of 1′ or more, and the common names people know (*M 81, Bode's Galaxy*; *Barnard 33, Horsehead Nebula*);
- **bright stars with a proper name** from SIMBAD, such as Alnitak or Betelgeuse, brighter than magnitude 5 (most telescope fields have none);
- **variable stars** from the AAVSO Variable Star Index (VSX), down to one magnitude fainter than the star depth. They are asked of VizieR at CDS, then of the Harvard and IDIA copies of that catalogue when Strasbourg does not answer.

The detection report uses the catalogue too, when it was fetched before **Detect Moving Targets**: names on the session picture and the detection map, VSX matches for the variable-star candidates, and the field depth. It also fetches faint Gaia stars, down to magnitude 20.5, in four small patches of the field, for the **Field depth** of the report (see [Reading the report](#4-reading-the-report)). A catalogue fetched before these were added has no common names, named stars or faint stars: click **Fetch Sky Catalogue** again to get them.

After the fetch, SpacePixels measures the catalogue's stars, with the faint patches, on the middle frame of the session, to see how many can serve as comparison stars for the light curves of moving objects: not saturated, not near an edge or spoiled, and with a signal-to-noise of at least 20. With fewer than 10, the **2 Astrometry** status shows ⚠ and its tooltip says why: on a large telescope every star of the catalogue may be saturated (raise **Star Depth**, up to 18, and fetch again), and on short exposures they may be too faint. On 21 reference sessions this found 11 to 17,000 usable stars.

The fetch runs in the background, so you can keep working. The status bar shows each step and how long it has taken. The stars take longest, about 20 to 30 seconds for a 4° × 3° field to magnitude 15; each magnitude deeper roughly doubles the stars and the wait. Meanwhile the button reads **Cancel Sky Catalogue**. The catalogue is saved next to the frames as `sky_catalogue.json` and comes back by itself when you import the folder again. Click the button again to fetch a fresh one, for example after changing the star depth. The file also keeps a row for every question that was asked.

The **2 Astrometry** status shows what is loaded, including how many frames are solved and whether the plate-solution correction is in use. While a fetch is running, and once a catalogue or the asteroid and comet predictions are fetched, a small ⓘ beside that status opens the fetch summary. The window is titled with the folder name. It lists each service, whether the question succeeded, failed or was not asked, what came back (a count, including zero when the service answered and the field had nothing), and the reason when it failed or was not sent. Cancelling keeps the finished rows and marks the rest as not asked. Each SIMBAD question is its own row, so a later failure keeps the objects already returned. Each Gaia copy that is asked for the faint patches has its own row. A patch that fails on one copy is asked of the next, and the patches already fetched are kept. A catalogue query can be copied and tried again at the service. JPL addresses open in the browser. The saved address is the request that was sent, and it includes the observing site. An older file has only the problem sentences: the summary lists those and has no links. The status tooltip keeps the plate-solution detail and points at this window.

In every viewer (Blink, Preview Frame and Manual Transient Inspection), **Catalog annotations** (A) in the side panel draws the catalogue on the frame in off-white: crosses for stars (larger for brighter stars), diamonds for variable stars and dashed outlines for deep-sky objects, with their size and orientation. A known variable is drawn orange, instead of off-white, when VSX publishes a period and that period is at most twice the session. The session is the span from the start of the first exposure to the end of the last. A period VSX gives only as a lower limit stays off-white, and so does a variable with no period. On a session of three hours, a period of six hours is orange and a longer one is not. The ⓘ beside **Known variables** says how many on the frame are orange and what the span is. Hover or click it. The orange marks hide with the other known variables. Its rows choose which of these are shown, and whether the asteroids and comets are (see [Known asteroids and comets](#known-asteroids-and-comets)). The status bar and a tooltip beside the pointer name the object under the cursor, even when its label is hidden to reduce clutter: above *NGC 2236 · open cluster · 8.4 × 8.4′*, or for a variable star for example *V0623 Mon · LB · 13.30–14.60 V* (followed by the estimated change over the session when the amplitude, period and exposure times are known, such as *up to ~0.64 mag in 3.0 h* or *<0.01 mag in 3.0 h*). When there are too many marks on screen to tell apart, only the brightest stars and variables (or the largest-change variables while **Change** filtering is active) and the largest deep-sky objects are drawn, and a note says so: zoom in to see more. Names and magnitudes are written next to the marks once few enough are on screen; the long survey names of many variables (such as *Gaia DR3 3131…*) only when you zoom further in.

Each row's **Aa** hides or shows its names and magnitudes while keeping the markers and hover identification; star labels are off by default. Four inline sliders filter what is shown, each with its rightmost position showing everything fetched:

- **Faintest** under **Known stars** limits stars by Gaia G (or V for named stars). Unknown magnitudes remain visible.
- **Faintest** under **Known variables** limits variable stars by their catalogue brightest magnitude. Unknown magnitudes remain visible.
- **Change** under **Known variables** sets a minimum estimated magnitude change during this session, combining the catalogued amplitude and period with the session's observing span. Dragging it left keeps only variables expected to change by at least that amount and hides variables with smaller or unknown change. It does not predict eclipse timing, and it is hidden when the session has no exposure times or no variable reaches 0.02 mag. While it is active, zoomed-out thinning keeps the largest expected changes first.
- **Faintest** under **Known asteroids & comets** limits asteroids and comets by their predicted V (a comet's total magnitude), including fainter objects added by Identify all; unknown magnitudes remain visible.

Deep-sky objects are not filtered by these sliders. The limits are remembered for subsequently opened viewers; viewers already open keep their own limits. Density thinning still applies. The controls affect only the viewer, not catalogue downloads, measured variable candidates, detection or exported reports.

If a viewer is open when the catalogue arrives, the frame does not change: the **Catalog annotations** switch becomes available and a note in the section says *Sky catalogue ready · A shows it*.

### Known asteroids and comets

![Known asteroid 767 Bondia annotated in the Lagoon Nebula field, with its predicted ring](docs/images/manual/ui-asteroids.jpg)

Once one frame is plate-solved, **Fetch Asteroids and Comets** in **2 Astrometry** asks NASA JPL which known asteroids and comets cross the field of your frames during the session, and where each one is at every frame's time. It sends JPL the field, the frame times and your observing site (or your IAU observatory code); the site comes from the FITS headers, or from the **Astrometry Config** tab when they have none. The frames need their capture times (`DATE-OBS`). When the field is below the horizon for that site during the session, the site cannot be where the frames were taken (most often a latitude or longitude typed without its sign: north and east are positive), and the fetch reports it as a problem: its predictions are for the wrong place, typically tens of pixels off for a main-belt asteroid.

- JPL's field search finds the objects brighter than the **Asteroid and Comet Depth** on the Astrometry Config tab (V 19 by default; configurable from 8 to 25), or deeper when your frames reach fainter. When the sky catalogue has been fetched, SpacePixels knows how deep the frames go (the Gaia G at which a star stands 5 sigma above the sky) and asks for objects one magnitude fainter than that, at most V 25, but never fewer than the setting asks for. The fetch summary says when it went deeper. On frames from a large telescope that reach about G 23.5, this fetches to V 24.5–25; with a fixed V 23, a V 23.2 asteroid crossing the field was missed. Changing the setting alone does not update saved predictions; fetch again. For comets JPL predicts the total magnitude, which can be off by a magnitude or more. A second search looks for near-Earth objects up to 5° around the field: fast ones can cross the field during the night. A third search asks IMCCE's SkyBoT for the objects in the field, to the same depth: its catalogue and JPL's differ for some objects, so the objects only SkyBoT knows are added, and JPL Horizons computes their paths too. SkyBoT takes only an IAU observatory code, so without one it searches from the Earth's centre; the paths are still computed for your site.
- JPL Horizons then gives each object that passes over the frame its position, predicted magnitude and position uncertainty every 10 minutes over the session (every 2 minutes for very fast ones). The viewers place the object at the middle of each exposure. Both services compute from today's orbits with the planets' pull included, so frames taken years ago are covered too, and objects discovered since are shown as well.
- The fetch runs in the background and usually takes from half a minute to a few minutes: JPL's field search is slow, more so for frames from many years ago and for a deep magnitude limit. Meanwhile the button reads **Cancel Asteroids and Comets**, and the status bar shows each step. The predictions are saved next to the frames as `solar_system.json` and come back by themselves when you import the folder again; they work without an internet connection from then on. Fetch again after changing the depth. The same ⓘ opens this fetch in the same window: the field search, the near-Earth search, the SkyBoT search, and Horizons. When SkyBoT fails, the fetch goes on with JPL's searches alone and says so. Horizons is one row for the objects that were asked, plus a row for each object it could not answer. That object is kept with the field search's straight-line path, without an uncertainty, and the summary says so. When every asked object failed, the Horizons row is failed as well. Objects past the limit of 300 are one row that was not asked, with the note to lower the magnitude limit. If the field search fails, the later questions are not sent. Each row also says how long its question took, including waits and repeated requests, and the Horizons row gives the total for all its objects. When JPL answers with a temporary error (HTTP 429 or 5xx), SpacePixels asks again after a short wait, or after the wait JPL asks for. When Horizons fails for five objects in a row (errors, timeouts or no connection), the remaining objects are not asked: they keep their straight-line paths, and a row says to fetch again later. JPL asks programs to send one request at a time, so SpacePixels never sends JPL two at once, also when a report lookup runs during a fetch. The saved file keeps these rows. The saved JPL address is the request that was sent, including the observing site, as described under [Annotate](#annotate-stars-deep-sky-objects-and-variable-stars).

In every viewer, **Catalog annotations** (A) then draws each object in off-white: a ring where it is predicted at the middle of the exposure with its name and magnitude (*194 Prokne 13.3*), a short line for its motion during the exposure, and its whole path over the session as a faint dashed line, so you can see where it comes from and goes. When the prediction is uncertain by more than the ring, a dotted ellipse shows the 3-sigma uncertainty. The tooltip names the object, its predicted magnitude, the uncertainty and JPL's orbit solution. The **Known asteroids & comets** row switches them off. The objects move from frame to frame in Blink, and an exported Blink GIF keeps them.

These are predictions, not detections: an asteroid may be too faint to see, and a detected track is not identified just because a prediction is near it. On a plate-solved frame the predictions agree with detected known asteroids to well under a pixel when **Align markers to corrected plate solution** (C) is on; the FITS header solution alone can be several pixels off. If all known objects sit along their paths ahead of or behind the detections, the frame times are probably off, for example camera local time written as `DATE-OBS`.

Reports with saved predictions include an **Asteroids and comets** section. Its first table, **Tracks and faint movers**, gives every moving-object track and faint mover a status against the predictions:

- **Known**, with the object's name: its position and motion agree with one predicted object.
- **Check**: it agrees with several objects, or only if the frame times are shifted, which points to the clock or the observing site; or nothing known agrees and it moves unusually for a main-belt asteroid (see below).
- **No known match**: no predicted object agrees. The note names the depth of the predictions, such as *V* 24.0: a fainter or unknown object can still be there.
- **Not compared**: the predictions do not cover the session.

When the saved predictions stop well above how deep the frames go, a note at the top of the section says so: known objects fainter than the predictions are missing, so a finding can show **No known match** although it is known. Fetch the asteroids and comets again, then detect again or use **Compare again** in the Asteroids & Comets window.

For a known object the table shows the **O−C**, the detected position minus the predicted one, in arcseconds (RA scaled by cos Dec): the mean offset, the scatter (RMS) and a small plot of every frame, RA filled and Dec hollow. For a faint mover these are fitted positions, not separate measurements. When the plate solution, the frame times and the observing site are right, the known objects scatter around zero; on a deep test session the three known asteroids were 0.05–0.20″ off on average, with 0.09–0.22″ scatter. A mean offset well beyond its scatter in every known object points to one of the three rather than to the objects. When the observing site cannot have seen the field during the session, a red note at the top of the section says so.

The **Motion** column also compares each object's motion with that of a main-belt asteroid on a circular orbit between 2.1 and 3.3 AU, seen in the same direction at the same time: hover over it for the expected rate and direction. Moving faster than 1.5 times the fastest such rate suggests a near-Earth object; slower than half the slowest, a more distant one such as a Jupiter Trojan, Centaur or trans-Neptunian object (not judged near a stationary point, where every main-belt asteroid slows and turns); in a direction more than 25° off (more for slow motion), a high inclination or a near-Earth object. An object with no known match and such motion is marked **Check**; a known one keeps its name with the note. This is a screen of one night's motion, not a classification: eccentric and more inclined orbits and the motion's own error widen the range, and only an orbit from more nights tells what an object is. On a deep test session the three known main-belt asteroids and 22 of 23 unmatched objects moved as expected (22–29″/h); a known near-Earth asteroid, at 209″/h where a main-belt asteroid would move 25–35″/h, is marked as possibly near Earth.

The second table, **Predicted objects in the field**, shows predicted magnitude ranges, sampled path coverage, kept frames with data, star-mask intersections, ordinary-track comparisons and the existing FM fitted-path comparisons. Predicted V or comet total magnitudes and the sampled stellar Gaia G field depth have different passbands and detection requirements. An object with no compatible reported finding is not a measured completeness failure: blends, masks, aperture coverage, rejected frames, disabled or truncated searches, catalogue limits and omitted report categories can matter.

![The Asteroids and comets section of a report: known, unmatched and Check findings, and the predicted objects in the field](docs/images/manual/report-known-asteroids.png)

This excerpt comes from a 60-frame archival session from a large telescope (120-second exposures; the frames reach about *G* 23.8 and the predictions were fetched to *V* 24.0 from JPL and SkyBoT); the rows of the other findings are left out. Three ordinary tracks are known main-belt asteroids, with an O−C scatter of 0.09–0.22″: **T1** (649341, 2011 DK30), **T2** (800463, 2014 FM90, *V* 23.2) and **T3** (2022 QJ95). **T4** moves like a main-belt asteroid but agrees with no known object, and MPChecker finds none within 1′ either. The faint mover **FM7** moves at 51″/h where a main-belt asteroid there would move 22–29″/h, so it is marked **Check**. In the second table, 495807 (2017 FA97) crossed only part of the frames and has no compatible finding in this run.

The table includes objects predicted inside the image at one or more exposure midpoints across the session. The saved fetch also allows a 5% field border and extra time around the session, so its total can be larger than the in-field count. Entries without an in-field midpoint are omitted from the table; the complete inventory and comparison evidence remain in `report-data.json`. This sampled coverage does not test every instant within an exposure.

Each object has a **JPL object details** link built from its saved number or designation; opening it needs an internet connection, but generating the report needs no additional fetch. Finding badges open the corresponding report card, and expandable evidence keeps the measured distances and clock diagnostics available. Moving-object track cards show **Possible identification** with the compatible asteroid or comet names when position and motion agree at the recorded times. Competing names remain explicitly ambiguous; agreement that requires a trial time shift is shown only in the comparison table.

Ordinary-track comparisons require at least three actual centroids at known UTC exposure midpoints, positional agreement and agreeing rates. The displayed screen combines the supplied ephemeris 3-sigma RSS with an empirical pixel floor of the larger of one pixel and star jitter. Missing ephemeris uncertainty is labelled explicitly. Centroid and plate uncertainties and ephemeris covariance are not modelled, so these are review comparisons, not confirmed identities. All plausible matches stay visible, with their measured residuals saved in `report-data.json`.

When supplied ephemeris uncertainty is at least as large as the frame diagonal, the table says **Orbit too uncertain for comparison** and retains the supplied scale in its explanation. Such an uncertainty cannot distinguish ordinary tracks within this field and supplies neither a track identification nor a clock comparison. The predicted object remains in the inventory; its uncertainty is not replaced by an artificially precise value.

The table's **Clock check** considers along-path time offsets only when shifted positions can be checked inside the saved ephemeris samples. A common suggestion needs at least two independent, unambiguous objects with supplied uncertainties, agreeing offset signs and overlapping review intervals. Positive seconds mean **add** to the recorded capture time. The position-tolerance equivalent is not a statistical clock-error bar. WCS, centroid, observer-site or orbit errors can imitate a time offset; large offsets outside the saved prediction span cannot be checked. No frame timestamp is corrected automatically. [JPL documents the supplied formal 3-sigma quantities](https://ssd.jpl.nasa.gov/horizons/manual.html#observer-table).

New Horizons fetches save samples from fourteen hours before the first exposure to fourteen hours after the last, so the clock check can verify common local-time/UTC mistakes without extrapolation. Object discovery and the field-crossing test still use the observing span and its original motion margin; this does not search every possible field at every time offset. Refetch predictions to add the extended samples to an older cache. A field-search fallback without Horizons still has no supplied positional uncertainty and cannot establish the common-clock diagnostic.

A clock comparison also needs observed and predicted displacement greater than twice its positional review tolerance over the measured track. The report saves original midpoint times, trial prediction times, observed/predicted pixel positions and residuals for both the nominal and shifted comparison. Shifted RMS and maximum separation are shown beside the suggested offset. This is review evidence; the original timestamps stay intact.

Stars are moved from the catalogue's Gaia epoch (J2016.0 for DR3, J2017.5 for DR4) to the date of each frame. Only the sky coordinates of the field are sent to the services. SIMBAD is asked at IDIA first, then at CfA Harvard and CDS Strasbourg. Gaia stars and the faint field-depth patches always stay on the chosen release: DR3 asks VizieR, the ESA Gaia archive, ARI Heidelberg (`/dr3_tap/sync`), and the VizieR Harvard and IDIA mirrors (or ESA first when logged in); DR4 asks the ESA Gaia archive and then ARI Heidelberg (`/tap/sync`). Variable stars are asked of VizieR, then the Harvard and IDIA copies. A copy that does not answer in time, cannot be reached, or answers HTTP 404 is not asked again during that fetch. A query error, including a full queue, is asked again. The observing site is never sent.

Session metadata is loaded during background import. Catalogue, correction and Auto-Tune saves run in an ordered background queue, so slower storage does not freeze the window. A detection uses the catalogue and correction as the window shows them when it starts, without waiting for a save. If the catalogue or the correction cannot be saved, for example because the dataset folder is read-only, it stays in use until SpacePixels closes, in the viewers and in the reports, and a warning says it was not saved; Auto-Tune save failures are also reported. Closing SpacePixels waits for queued writes without blocking repainting. Importing a new folder closes every open viewer for a fresh start.

#### Correct plate solution

![The same corner of a wide field, as in the FITS header and corrected to the stars](docs/images/manual/ui-correction.jpg)

A plate solution in the FITS headers is rarely perfect: in the corners of wide fields the catalogue stars can land several pixels from the real stars, as on the left above. After the catalogue arrives, SpacePixels checks the solution in the background: in every frame it finds the stars, matches them with the Gaia stars, and works out a correction for the whole session (including the distortion of the optics) and a small one for each frame. On the reference sessions this brought the stars from 0.3–4.9 px down to 0.07–0.3 px (median); it takes from a few seconds to about half a minute for large sessions.

A new fit is **applied automatically** when it reduces the median position error by **more than 1 pixel** and also improves the 90th-percentile error. The **2 Astrometry** status shows the before/after values, for example *Plate solution corrected · 4.85 → 0.10 px*, and the completion message says it was applied automatically. Use the compact **Apply** checkbox beside that status to switch an available correction on or off, or **Align markers to corrected plate solution** (C) in a viewer's Catalog annotations section. An explicit choice is saved and kept when refetching/refitting the same solution. Import restores the saved choice. It is one setting for the session: it applies in all viewers at once, to the cursor RA and Dec, and to the report of the next **Detect Moving Targets**, so the positions, the JPL, SkyBoT and SatChecker lookups and the VSX matches of variable stars use the corrected coordinates (in tests, VSX matches moved from about 3″ to under 1″). A report written before keeps its coordinates until you run the detection again. The correction is kept next to the frames as `plate_correction.json`, with the setting; your FITS files are never changed. If saving fails, the current choice stays active for this session and the status explains that it was not saved.

When a field has few bright stars, SpacePixels fetches fainter Gaia stars from the same release for the check. Switching a session's Gaia release discards the previous release's plate correction and fits a new one against the newly fetched release. If too few stars can be matched (clouds, very few stars), the status line says so and the solution in the headers stays in use.

<sub>Gaia data: ESA/Gaia/DPAC. SIMBAD and VizieR: CDS, Strasbourg. VSX: AAVSO.</sub>

### Asteroids & Comets

The **Asteroids & Comets** window takes the moving objects of a report further: it identifies them against the known asteroids and comets, reduces their positions against the session's Gaia plate correction (Gaia DR3 for Minor Planet Center ADES submission, or Gaia DR4 for review and orbit fitting), measures their light curves, fits preliminary orbits, and writes the observations as an ADES file for you to submit. Open it with the **Asteroids & Comets…** link in **4 Detect**, under the last report (for an iterative run, choose the report folder of one pass). It needs a plate-solved session with the sky catalogue fetched, and works best when **Fetch Asteroids and Comets** has run before the detection (see [Known asteroids and comets](#known-asteroids-and-comets)). Its steps are **Identify**, **Measure**, **Check** and **Export**.

![The Asteroids & Comets window: the findings with their status and kind, T2 (2022 QJ95) named above its animation, its observations, and its saved orbit](docs/images/manual/ui-asteroids-comets.png)

- The list on the left shows every moving-object track and faint mover with its status and **Kind** (**Track**, **Faint mover**, or **Trailed faint mover**). Above the animation, the selected finding is named with its kind and known name, if any; for a faint mover it also gives the **Score** and any **Weak signal** note (the score is also listed under **Identification**). **Export** marks the objects to put in the file; tracks that are Known or have No known match are marked at first. Faint-mover paths that enter or leave the frame mid-session are clipped to the visible sensor area so blinks, light curves and sub-stacks use only on-sensor frames.
- Above the list, **Compare again** compares every object with the session's current saved predictions, by the same rules as the report. After a new **Fetch Asteroids and Comets** it updates the identifications without detecting again, and lists what changed. Nothing is sent.
- **Identify all…**, beside it, looks for every known asteroid and comet near your objects, without a magnitude limit. It asks the same services as **Fetch Asteroids and Comets** in the same way (the JPL and SkyBoT field searches, then JPL Horizons for the positions over the session, for the observing site), but only about the objects within 1′ of one of yours at the middle of the session, and about all of them however faint. Each object is then compared by the same rules as the report and **Compare again**: it is **Known** when it follows one prediction within the prediction's uncertainty (or **Check** when it follows several). A long track may have up to a tenth of its frames outside the tolerance, none beyond twice it, as long as its RMS is within it: one stray centroid, for example where the track passes a star, does not break the identification. Tracks under ten frames must agree in every frame. The known objects it found are added to the session's saved predictions, so Preview, Blink, **Compare again** and the next report know them too; they are marked as added by Identify all, and the predictions stay complete only to the magnitude of the fetch. Without saved predictions they are used in this window only. For each of your objects it lists the known ones within 1′, with their distance and how much their motion differs, as MPChecker would; the motion agrees within the larger of 5″/h and a quarter of the object's speed. When another of your objects lies nearer to the same known one, that is said: two findings near one object are often two pieces of its track. An unidentified object that no prediction confirms but that has a known object within 1′ with agreeing motion is marked **Possible**, named after the nearest such object, with its identification giving the details to check, for example a poorly known orbit. A Possible object is exported by its tracklet ID, not by that name; the MPC links it to known objects itself. It sends the field, the time and the observing site, as **Fetch Asteroids and Comets** does. While it runs the button reads **Cancel Identify all**. A short line above the list gives the result, and the ⓘ beside the buttons opens the full list of confirmed changes and every object's nearby known objects (after **Compare again**, the list of changes).
- **Check MPC ITF…** checks every object against the Minor Planet Center's **Isolated Tracklet File** (`itf.txt.gz`) — unlinked tracklets already submitted worldwide that do not yet have a catalogued designation. Because the MPC offers no online cone-search API for the ITF, SpacePixels asks before downloading the ~130 MB gzipped archive into `spacepixels_mpc_itf` in your home folder (and on later runs lets you scan the cached copy offline in a few seconds or check for a newer daily snapshot via `If-Modified-Since`). It reports both **same-night matches** (showing which unmatched tracks have already been reported to the MPC as unlinked tracklets vs. which are unreported) and **nearby-night linear candidates** within ±15 days (to check with an orbit fit). Results appear in the **Identification** column and the **Nearby & MPC ITF matches** table (the ⓘ icon beside its heading explains how **Offset** and **Motion** are calculated and their uncertainties), and the full list opens via the ⓘ link beside the buttons.
  - **Testing a trial orbit with an ITF candidate:** When an object has ITF matches in the **Nearby & MPC ITF matches** table, the **Test orbit with ITF…** button appears beside the table heading. Select any `ITF nearby` or `ITF same night` row and click **Test orbit with ITF…** — or double-click the row directly (if no row is selected, clicking the button automatically picks the closest nearby-night ITF candidate). SpacePixels runs a **read-only** preliminary orbit fit combining your selected observations (plus any already-linked nights, using each night's observing site) with the ITF tracklet's retained 80-column MPC observations (treated geocentrically, since `itf.txt.gz` carries only the three-character station code). The result dialog reports the combined arc length, separate RMS for your observations versus the ITF observations, orbital elements, and a link verdict: **Likely same object** (`overall RMS ≤ 1.5″`), **Possible link (check ITF station parallax / timing)** (`1.5″ < RMS ≤ 4.0″`, which can occur for close NEOs under geocentric ITF approximation), or **Unlikely link (large residuals)** (`RMS > 4.0″`). From that dialog you can open **View 3D orbit** (comparing the trial orbit against your single-night orbit) or launch **Follow-up planner for the trial orbit…** to get a much tighter multi-night recovery pointing for your next observing session. The trial fit is strictly read-only: ITF observations are never saved as your measurements, never linked in `linked_nights.json`, and never included in your ADES export (submit only your own astrometry; the MPC links it to the ITF automatically).
  - **Before you export:** an object that goes to the MPC as a new one, but that **Identify all…** or **Check MPC ITF…** has not covered, is named among the notes above the MPC file, on this night and on each linked night in the file. It does not stop the export.
- What **Compare again** and **Identify all…** change is saved beside the report as `later_identifications.json`, and the window shows it again when it opens that report. **Identify all…** and **Check MPC ITF…** (as well as the command line's `identify` and `itf`) also save their coverage and structured match results — including nearby known objects, MPC ITF matches with their retained observations for **Test orbit with ITF…**, partial-check warnings, and the observing site and plate-correction identity used — atomically into `identification_checks.json`. Reopening the report restores those tables and the ⓘ details offline (no online request is sent on open), clearly labelled as **saved results** with their timestamp and ITF snapshot date. If the observing site or Gaia plate correction has changed since a check ran, the saved details stay visible as history but are marked **out of date** (and **Test orbit with ITF…** and ITF **Next step** hints wait until you refresh). Click **Identify all…** or **Check MPC ITF…** whenever you want a fresh check. The report's own files are not changed: a new detection writes a new report with its own identifications.
- The picture shows the selected object in each frame, **Object-centred** (the object stays in the middle) or **Star-centred** (the stars stay still and the object moves), with two ticks, from the left and from above, at the measured or fitted position, which leave the object itself clear — or, for a **Trailed faint mover**, parallel flanking rails matching the expected per-exposure trail length and orientation (also listed as **Trail / exposure** under **Identification**). While an object's frames are first being read from disk, the animation area shows a progress bar and current filename; loaded objects stay cached while the window is open so switching back is instant. **Play**, the arrows and the slider step through the frames, and the local **Stretch** controls apply the same per-frame stretch functions as Preview Frame and Blink (**Asinh** by default, using each frame's own histogram so sky background shifts across the night do not darken frames; changes stay local to this window and do not affect other viewers, and **Reset** restores the selected function's defaults). **Even out frames** (off by default) evens the frames out as the report's animations do: each frame is shown against its own sky, a frame that lost starlight to cloud is brightened by the loss the report's [Transparency Check](#transparency-check) measured (at most four times, and the caption under the picture says *cloud, brightened ×2.1* from 1.5 times), and all frames then share one stretch made from all of them, so the object's brightness can be compared from frame to frame. It changes only the picture, not measurements or exports. For faint movers whose report includes saved review assets, **Residual & stack** (on by default) shows the synchronized **PSF-filtered residual** (with an adjustable **Residual ±** range) and **Whole-session shift stack** (or **Line-filtered shift stack** for trailed faint movers) beside the source frames.
- **Evidence**, the third tab beside **Observations** and **Light curve**, shows the selected object's frames over its path (up to 40, spread evenly) stacked three ways, for this night and each linked night: on the stars, where a moving object smears out or disappears; along its motion, where it becomes a point while the stars trail; and along its motion with the static sky subtracted, where only the object is left (left out, with the reason, when it moves less than four star widths). Each row gives the night's date, times, frames, filter and detector, with a scale bar and north and east. **Steps** shows a night a few frames at a time, stacked along the motion, as the evidence pack's animation does: the object stays at the ticks while the stars move past. The frames are read when the tab is opened, once per object while the window is open. **Export evidence pack…** writes the objects ticked for the MPC file as a pack to share with observers or archives (showing a moving progress bar and live stage text beside the button while it builds): the summary (HTML, and PDF when Edge or Chrome is installed) with the orbits, the nights, how each night was found and every reported position with its offset from the orbit and provenance (filter, per-position S/N, single frame or sub-stack, and source FITS files with `DATE-OBS`); the ADES file covering every exportable linked night of each ticked object (known, designated or unidentified, detected or recovered — unless **This night only** is ticked), with Gaia G magnitudes measured across those nights; SHA-256 checksums, `REPRODUCE.txt` (workspace directory layout, step-by-step source-frame, 16-bit preparation and `spacepixels-cli` instructions, plus any per-session archive manifests under `manifests/`), each detected session's saved `detection_config.json` (plus filtered workspace `mpc_context.json` and pack text notes under `settings/`), and the software version/commit in a **Reproducibility** section; the pictures (including one labelled picture per reported sub-stack with its time and S/N); an animated GIF per night; an MP4 per object when ffmpeg is installed; and two zips, everything and a small one for e-mail. The pack needs the MPC file, so the button works once **Export · ADES PSV** shows it; until then its tooltip says why, and clicking it lists what is missing. The pack is built as the command line builds it (see **Evidence packs** below): its pictures follow the orbit (the one fitted in this window, else one fitted to the nights), a linked recovery report is a night found along the orbit, with the search from the other nights and a fit without it, the checks list each night's known-object and Isolated Tracklet File checks and the session's known-asteroid O − C astrometry against JPL Horizons when saved predictions exist, and each night's program and observers come from the workspace's `mpc_context.json` when the report lies in a workspace that has one. An object of one night without an orbit is shown along its own positions, as on this tab.
- Under **Identification**, each identified object name includes a **JPL details** link (the same JPL Small-Body Database lookup used in the HTML report) so you can inspect magnitude, orbital elements and physical data directly, alongside the session's predicted `V` magnitude when available.
- The table lists the object's observations: each detection's position reduced against the session's Gaia stars (the **Astrometry** row under **Identification** shows the release used), its time (the middle of the exposure), its offset from straight-line motion and its uncertainty. Saved faint-mover sub-stack measurements preserve the release they were reduced against even if the session is later switched to another Gaia release. The MPC asks for a few good observations per night, spread over about an hour, so six spread over the arc are ticked at first; **All** and **None** change that, and the straight-line RMS of the ticked and of all observations shows whether they belong together.
- On the right, the details the MPC needs: the observatory code (from Astrometry Config; **Check with JPL** looks up its station and compares it with your observing site), submitter, observers, measurers, telescope and detector, and the **E-mail for MPC replies**, which is never written into the file. **Save details** keeps them in your settings.
- **Export · ADES PSV** shows the file as soon as nothing is missing, or says what is. A known numbered object is reported by its number, an unnumbered one by its designation, anything else by a tracklet ID such as *S082403* (S, the night's month and day and a number: the MPC asks for seven characters or less). An object with a single observation blocks the file: the MPC returns a whole batch that contains single positions. **Copy** and **Save .psv…** give you the file. Each observation's Gaia G magnitude is added as `spacepixels-cli export` adds it (see [CLI.md](CLI.md#export)): measured with all the object's reportable positions of its night, on the session's saved Gaia DR3 stars. Measuring starts as soon as the file is shown; a moving bar under the file says *Measuring magnitudes…*, and then the line says how many positions have a magnitude and, for a night without any, why (no saved Gaia catalogue, too few comparison stars, too faint, and so on). Magnitudes never stop the file: a position without one goes in with its position only. Each night is measured once while the window is open, so ticking positions does not read the frames again. **Copy**, **Save .psv…**, **Test with the MPC…** and **Export evidence pack…** used while the magnitudes are still being measured ask whether to wait for them or go on with positions only. **Check schema** checks it against the ADES submission schema, which SpacePixels fetches once from the IAU's ADES repository (it keeps it in `spacepixels_ades_schema` in your home folder). **Test with the MPC…** sends the file and your e-mail address, after you confirm, to the MPC's test service, which checks it as it would a submission but does not process it, and shows the answer. The submission ID in that answer (such as *2026-11-15T05:07:48.070_00000y22*) is the confirmation that the MPC received the file: the MPC documents no e-mail for test batches, and its submission-status service does not list them. A real submission is acknowledged by e-mail. SpacePixels never submits observations; you do that yourself.

#### Reporting to the Minor Planet Center

**Before you report.** Anyone may report to the Minor Planet Center; what matters is the observatory code and the quality of the astrometry, which the window's **Before you report** note summarises with a link to the MPC's reporting guide:

- Observations from your own telescope need your own observatory code. To get one, the MPC asks for astrometry of at least ten numbered near-Earth asteroids, fainter than magnitude 16, on two nights each, reported under the code XXX; a code is not assigned when the residuals are large.
- Observations measured on someone else's public archive images use that telescope's observatory code, with its observers named as observers and you as the measurer. The MPC lists a contact for each such archive (its SARC list) and asks you to write to them before submitting.
- The MPC expects good astrometry of known objects before new discoveries, so report known objects first. Report only clear detections, never single positions, and only final measurements.
- One file usually holds all the objects of a night from one site: the MPC mixes object types freely in a batch, and the window writes every object marked for export into one file. The MPC asks for new near-Earth object candidates to be submitted separately from other astrometry, so export such an object in a file of its own.
- A possible new object is reported with its tracklet ID; the MPC links it to known objects first, and designates it once a reliable orbit is possible, crediting the earliest identifiable observation. The MPC gives one object's nights the same temporary designation only when they are reported in one submission and you are sure they are the same object, and it designates new objects only from more than one night: link the nights (see [Objects seen on more than one night](#objects-seen-on-more-than-one-night)) and the window puts them in one file under one tracklet ID. **MPChecker…** copies the time, position and code of the object's middle selected observation and opens the MPC's MPChecker, where you paste them to see which known objects are near; the MPC offers no programmatic access to it. When no observatory code is configured, SpacePixels asks whether to use `500` (geocentric) or enter an MPC code explicitly.

The positions need the plate correction fitted against Gaia (fetch the sky catalogue on the plate-solved session): that fit ties them to the catalogue named in the file. **MPC ADES export requires observations reduced against Gaia DR3 (`Gaia3`)** until the MPC publishes an accepted DR4 `astCat` code; sessions reduced against Gaia DR4 still support full review, light curves, and orbit fitting (including local Find_Orb), and can be refitted against Gaia DR3 before exporting for the MPC. Each uncertainty combines the centroid error, from the detection's size and signal-to-noise, with the plate fit's scatter. The file adds 0.1″ to each in quadrature: positions of one object on different nights scatter about its orbit by about that much more than measured, for example from faint images, the atmosphere and colour, and the MPC weights each position by its uncertainty. A measured 0.05″ is written as 0.11″, while a measured 0.5″ hardly changes. A faint mover is too faint for single frames, so its positions in the list start as points of its fitted path. Selecting a faint mover automatically splits its frames in time order into three independent groups (as the MPC requires), stacks each group along the motion after subtracting the fixed stars, measures the centroid in each (noted K, stacked in the file), and then automatically measures its light curve (selecting a track also measures its light curve automatically). A **Cancel** button appears while a measurement is running (and **Retry** only if cancelled or failed), and completed measurements are saved beside the report so revisiting an object is instant. Each sub-stack must show the object clearly (signal-to-noise of at least 5, with the centroid near the path); otherwise the faint mover is marked **Weak**, and that sub-stack stays out of the file, ticked or not, with a note saying so, since the MPC asks not to report marginal detections. The same holds for a linked night's sub-stacks, as in `spacepixels-cli export`. A sub-stack measured at a signal-to-noise of zero or less found nothing there, so it gives no position. On a test session, FM1 gave three clear sub-stacks (signal-to-noise 26–32) within 0.03″ of a straight line.

Reports written before version 2026.11-03 lack each detection's size and signal-to-noise, and the statuses. The window opens them for review, sub-stacks and orbits, says so under its title, and does not export their tracks, whose uncertainties would count only the plate error: detect again to export them.

#### Objects seen on more than one night

When you have observed an object on another night too, with its own session and report, link the two: **Link another night…** under **Other nights** asks for the other night's report folder (a `detections_…` folder), reads it and asks which of its objects is the selected one. Each choice shows its position offset from the fitted orbit (or from this night's straight motion when no orbit has been computed), its distance from the prediction in standard deviations (`σ`: 3σ is the edge of the uncertainty ellipse), how many of its positions lie inside the ellipse, and its sky rate/PA differences (`Δv`, `ΔPA`). An object identified by the same name is suggested first, otherwise the motion-agreeing match closest in σ. A wide ellipse can hold several unrelated asteroids moving alike: when more than one object agrees with the orbit, the dialog says so, and the suggestion is then only the closest. Both tracks and faint movers with saved sub-stack measurements (`mpc_measurements.json`) can be linked across nights. Link only when you are sure.

- The link is saved beside both reports as `linked_nights.json`, so the window shows it from either night, and the nights of a third report linked to either are found as well. The other night's positions are reduced from its own report folder: its frames' headers, plate solution and Gaia plate correction, in the session folder above it. **Other nights** shows the visits. **Linked nights…** opens the visit table and **Unlink all…** removes this object's links to the group.
- **Compute orbit** then fits all the nights together: this night's selected observations and six spread over each other night. It also fits this night alone and shows both, the one-night orbit dashed in the **Orbit** window, so you see what the other nights add. On the test asteroid (a main-belt asteroid, *a* = 3.17 AU, *i* = 11.5° by JPL), one night of 2.5 hours gave *a* = 2.95 ± 0.98 AU and *i* = 8.7 ± 6.0°, and two nights three days apart gave *a* = 3.27 ± 0.20 AU and *i* = 10.9 ± 2.9°. Three days still leave the eccentricity open (0.35 ± 0.14 against JPL's 0.14): a few nights narrow an orbit, they do not settle it.
- In the export, an object without a known identification takes its linked nights in one tracklet, named with the tracklet ID of its first night, as the MPC asks for one object's nights. Each night's report must have the detection sizes and signal-to-noise (version 2026.11-03 or later). **This night only** leaves the linked nights out of the file. An identified object is still exported night by night, by its number or designation; an object that has no identification on this night but is Known on a linked night is reported by that night's designation.

**Reporting a new object night by night.** The MPC's ways for a possible new object, and what the window does for each:

- **Each night as it comes.** Report the first night under its own tracklet ID, and tick **Submitted from this night** under **At the MPC** once you have sent it. The next night, link the two; a night marked submitted is left out of the file, so the new night goes alone under its own tracklet ID (a separate submission keeps its own ID; the MPC links the nights itself and e-mails which of your IDs became which designation). An object marked submitted is not ticked for export again when the window opens.
- **Both nights together.** Report nothing until you have two nights, link them, and send the one file.
- **Once the MPC has named it.** When the MPC lists an unidentified object on its NEO Confirmation Page, or gives it a provisional designation, enter that under **At the MPC** (below **Orbit · Built-in & Find_Orb**) in **MPC designation** and click **Save designation**. The file then names the object by it on this night and on every linked night, each night sent on its own: a number as its permanent designation, a provisional designation such as *2026 AB12* as such, and a NEO Confirmation Page designation as the tracklet ID. The MPC asks observers to use its designation, not their own ID, once it has given one. For objects already unambiguously **Known**, **MPC designation** and **Save designation** are disabled because the export already uses the catalogued designation, while **Submitted from this night** remains enabled (saving immediately on click) so you can still track whether you sent that night's astrometry.

What you enter under **At the MPC** is saved beside the report as `mpc_records.json` — including the exported temporary tracklet ID (`trkSub`) recorded when you tick **Submitted from this night** on an unidentified object, so NEOCP follow-up nights can immediately see which tracklet ID was submitted earlier — alongside a live **Next step** workflow hint (flagging suspected NEOs for prompt Night 1 NEOCP submission versus likely main-belt asteroids best recovered across 2+ nights before submitting together). Measured faint-mover sub-stacks, changed observation ticks and measured light curves are saved as `mpc_measurements.json` so they return when you reopen the window and can be linked from other nights. SpacePixels never submits: **Submitted** is your note of what you sent.
- One file and one orbit fit carry one observatory code. When the frames' headers place the nights more than 5 km apart, the window says so, does not export the nights together, and fits this night alone.

#### Orbits (built-in solver and optional Find_Orb)

**Compute orbit** fits a preliminary heliocentric orbit to the object's selected observations (at least three). Choose **Solver** to pick between **Built-in (SpacePixels)** and **Find_Orb (external)**:

- **Built-in (SpacePixels)** (default): runs directly inside SpacePixels on Windows, Linux and macOS with no external download or IAU observatory code required. It uses the site coordinates from each night's FITS headers first (`SITELAT`/`SITELONG`/`SITEELEV` and equivalents), falling back to the site coordinates configured in Astrometry Config (or geocentric if neither is set) — so even linked nights observed from different sites can be fitted together. Single-night and weakly constrained two-night arcs use topocentric Statistical Ranging with a Solar System orbital prior; well-constrained multi-night arcs use Gauss and Herget/Lambert initial orbit determination refined with N-body Levenberg–Marquardt (Sun plus Venus, Earth–Moon, Mars, Jupiter and Saturn). In the 3D viewer, **Uncertainty cloud** overlays representative sample orbits consistent with the observations so you can see how linking another night collapses the uncertainty.
- **Find_Orb (external)**: optional integration with Bill Gray's [Find_Orb](https://www.projectpluto.com/find_orb.htm) for full JPL perturbations and long arcs. On Windows, download the [64-bit console Find_Orb](https://www.projectpluto.com/find_c64.zip) and the non-interactive [fo64.exe](https://www.projectpluto.com/devel/fo64.exe) into one folder, run the console Find_Orb once (fo64 takes its settings from it, see [Gray's notes](https://www.projectpluto.com/fo_usage.htm)), then choose **Find_Orb program…** and pick `fo64.exe` (or `fo32.exe`). On Linux, BSD or macOS, [build](https://www.projectpluto.com/find_sou.htm) `fo` from source and pick that. Without a local Find_Orb program, selecting **Find_Orb (external)** copies the observations (station code and positions, never your name) and opens the online Find_Orb page to paste them; SpacePixels does not post them automatically because in tests the online service answered scripted requests with another user's earlier result.

**Follow-up planner…** shows where the fitted object will be on the following nights and how uncertain that is, to plan your next observations: select its measured observations, choose **Compute orbit**, then **Follow-up planner…**. See [Follow-up planner](#follow-up-planner).

The last orbit computed for each object is saved beside the report (`orbits.json`, with the possible orbits behind its uncertainty). When you open **Asteroids & Comets** again, the orbit is shown with the time it was computed, and **Follow-up planner…** opens on it at once, with no new fit. It is shown only while a new fit would use the same observations: if you tick or untick an observation, link or unlink a night (also from the command line), measure the sub-stacks again or change the site, the window says the orbit was fitted to other observations and asks you to compute it again. A trial orbit with an ITF tracklet is not saved.

Predictions use N-body propagation (Sun plus Venus, Earth–Moon, Mars, Jupiter and Saturn) with iterated light travel time. For built-in fits, the 3σ LOV ellipse encloses the posterior-weighted recovery orbit ensemble (99.5% credible region on short arcs) along its sky major and minor axes. When a plate solution is available, SpacePixels compares the LOV against your camera’s field of view and prints **multi-panel LOV mosaic pointings** (with 20% overlap) whenever the uncertainty exceeds a single frame, alongside an **Exposure guide** showing the maximum exposure to stay point-like versus short-trail search range. **Check MPC ITF…** adds same-night and nearby-night candidates to the plan table; you can also select any ITF row in the **Nearby & MPC ITF matches** table (or double-click it) and click **Test orbit with ITF…** to run a **read-only trial orbit** combining your observations with the ITF tracklet (treated geocentrically), check the RMS link verdict, view it in 3D, or open the **Follow-up planner for the trial orbit…** without ever exporting the ITF observations as your own. After observing, use **Link another night…** to compare measured objects against the fitted orbit at their observation time and site — showing position offset, whether the candidate lies inside the LOV ellipse, and sky rate/PA differences (`Δv`, `ΔPA`). Review the motion and images, save the link and fit again to include the new night.

The configured Find_Orb path is shown below the buttons, and the side panel summarises the fitted orbit in one line. A resizable **Orbit** window (**Show orbit** reopens it) shows the elements with their 1σ uncertainties, orbital period, residual RMS, near-Earth orbit probability and Earth MOID, alongside an interactive 3D view of the orbit, the Sun and the planets (Mercury through Neptune on inclined 3D orbits). Drag to rotate, scroll (or use **−**, **+** and **Fit orbit**) to zoom from close Earth encounters to the outer Solar System, Shift-drag or right-drag to pan, and switch between **3D**, **Top**, **Edge-on**, **Reset** and **Center** (**Sun**, **Object** or **Earth**, with a 1 LD lunar ring around Earth during close near-Earth flybys). Portions of the orbit above the ecliptic are drawn solid and portions below are dashed, with optional ecliptic grid and vertical height stems, planet and node labels, an Earth–object sightline, a motion trail and (for built-in fits) the **Uncertainty cloud**. Use **Play** / **Pause**, **Rev**, the speed selector, the timeline slider and **Epoch** to animate the object and planets in time; when the object is linked to other nights, **Compare this night alone** animates the single-night preliminary orbit (dashed violet) alongside the revised multi-night orbit so their divergence can be seen in 3D. **Save picture…** saves the current 3D view as a high-resolution PNG. Changing the selected observations drops the fit. An orbit from one night is very uncertain (on one test night, a = 2.36 ± 1.09 AU for an inner main-belt asteroid), and a good fit does not prove an object is real. With the object linked to other nights, the fit uses them too (see [Objects seen on more than one night](#objects-seen-on-more-than-one-night)). For a known object, its JPL object-details link opens JPL's own orbit viewer.

![The interactive 3D Orbit window: the preliminary single-night orbit of 2022 QJ95 from six observations over 4.3 hours, showing the fitted orbit, planets, Earth–object sightline, sample uncertainty cloud, orbital elements and timeline controls](docs/images/manual/ui-asteroids-orbit.png)

![Two linked nights in the 3D Orbit window: 2320 Blarney (1979 QJ) fitted across 3.1 days (cyan), compared with one night alone (dashed violet), alongside the orbital elements and uncertainty cloud](docs/images/manual/ui-asteroids-orbit-2nights.png)

#### Follow-up planner

The **Follow-up planner** window opens on the first dark hours after the latest observation and has four tabs:

- **Sky from your site** shows the whole sky as you would see it looking up, with the zenith in the middle, the horizon at the edge, north up and east to the left. It draws the bright stars, the Moon, and the object's path through the night. The dark window is shown above the chart. **Zoom to this night** shows only that night on the timeline. **Zoom to all nights** shows the whole forecast again.

  ![Sky from your site with the Moon, predicted asteroid path and timeline](docs/images/manual/ui-follow-up-sky.png)

  The orange path shows where the demo asteroid moves during the night. The blue bands below the sky mark the dark hours when it is high enough to observe. The header says until which night one camera field covers the prediction. This example uses a synthetic orbit, seen from Cerro Tololo.
- **Field chart** is a close-up around the predicted position, north up and east to the left:
  - the possible positions from the fitted orbit's ensemble, as dots, with the 3σ ellipse (solid) and about a third of it (dashed, roughly 1σ);
  - your camera's field, and the further fields along the uncertainty when one field does not cover it;
  - the night's path with hour marks, and your earlier observations when they are on the chart.

  The mouse wheel zooms. **Fit field** restores the automatic scale around the uncertainty and camera fields. The camera field labels follow the mosaic pointings in the plan. Use the layer checkboxes to control which points and paths are drawn. **Fetch Gaia stars** adds Gaia stars down to about a magnitude fainter than the object, for charts up to 1.5° across. They are shown while the prediction stays within the fetched area. Fetch again for a later night elsewhere.

  ![Field chart with the predicted position, orange uncertainty ellipse and blue camera fields](docs/images/manual/ui-follow-up-field.png)

  The blue rectangles show the camera fields to try along the orange uncertainty ellipse for the same synthetic orbit, on a night in December when one field no longer covers it.

- **Search a session** searches a later session's frames for the object along its prediction, also where it was not detected: a short visit of a few frames, or an object too faint to be detected on its own. See [Searching a later session](#searching-a-later-session).
- **Plan table** shows one pointing per row at the selected cadence. Select a row to see its exposure guide and mosaic below the table. Enter **Start UTC** or click **Start plan at selected time** to use the timeline's cursor. You can browse the timeline while keeping your plan start. **View text plan…**, **Copy plan** and **Save plan…** give the full text, including the ITF notes.
  - Click **Export…** next to **Save plan…**, choose a format and pick where to save it. **Ephemeris CSV** and **VOTable** show the row count and time span before saving the full plan. Both include UTC, J2000 coordinates, sky motion, visibility and the uncertainty ellipse when available. They indicate whether the prediction used the observing site or Earth's center. Single-time exports start at the selected valid row, and you can choose a different time in the dialog.
  - Choose **DS9 regions** and a **Pointing UTC** to overlay the position, uncertainty ellipse and any mosaic centers on a plate-solved FITS image in DS9.
  - The pointing exports (**DS9 regions** and **N.I.N.A. / APT**) list every camera field along the 3σ ellipse, also where the plan text and the field chart show only the middle ones. The dialog says how many pointings the file holds and whether they cover the whole ellipse.
  - Choose **N.I.N.A. / APT pointings (Telescopius CSV)** and a **Pointing UTC** to save fixed sky positions for the target or its mosaic panels. Use **Import Targets** in N.I.N.A.'s Simple Sequencer or **Object Browser → Custom → Import** in APT. The file sets the camera angle to 0°. Check the angle after import. If the observing time changes, export a new set of pointings for that time.

  ![Plan table with prediction rows, mosaic pointings and the Export button](docs/images/manual/ui-follow-up-plan.png)

  The plan for the same night lists the predicted positions first and, for the selected row, the mosaic pointings below. **Export…** is among the controls at the top of the tab. The controls wrap onto extra rows in a narrow window.

The timeline runs from the latest observation used in the fit until the 3σ uncertainty passes 2° or at most 60 days have elapsed. Its end and reason appear below the tracks. **Dark windows** marks the hours with the Sun at least 18° down and the target at least 15° up. **Recovery method** shows how frames taken then could recover the target. Green marks times when the 3σ uncertainty is within 3′ and the targeted search applies. Amber indicates where to run detection and use **Link another night…**. Drag or click the timeline, use the arrow keys (10 minutes) and Page Up/Page Down (a day), type a UTC time, or use **◀ Previous dark**, **Next dark ▶** and **Play**.

Below the fit summary, the header says until which night one camera field still covers the 3σ ellipse: **Observe by the night ending …**, after which a mosaic is needed. It says so instead when one field covers every night of the forecast, or when a mosaic is needed from the first night. Set the camera field under **Site & camera**; without one there is no advice.

The side panel gives, for the chosen time:
- the position in sexagesimal coordinates and the motion;
- the altitude and darkness (**observable** when it is dark and the object is 15° or more up);
- the predicted magnitude;
- the 3σ uncertainty, and how many camera fields cover it.

It also says how far the prediction can be used, the same levels as in the command line: **searchable in frames already taken** (up to 3′, what the targeted search of `spacepixels-cli recover` covers), **in one camera field**, **needs several camera fields**, or **too uncertain to plan** beyond 2°.

Under **Recovery** it says how frames taken at that time would recover the object: **targeted search possible** within 3′, or **only if detected** beyond. For an object found only as a faint mover, which may be too faint to be detected on its own, it advises planning a night in the green stretch.

**Pointing details** opens the decimal coordinates, azimuth, Sun and Moon information and the uncertainty ellipse's angle. **Copy pointing** copies the position, time and uncertainty as one line. **Open 3D orbit** shows the orbit among the planets at the same time. Drag the divider between the chart and the side panel to make the panel wider: its text reflows, so a wider panel needs less scrolling. Toggle **Pointing panel** to give the chart more room.

The planning site is where you will observe from next. It decides the altitudes, dark hours, sky view and positions, the plan and its exports; the camera field decides the frame on the field chart, the mosaic and the exposure guide. Neither changes the orbit: the fit always uses each night's own site, from its FITS header or, without one, from Astrometry Config.

Under **Site & camera**, the pointing panel always shows the site planned for, with its coordinates and where it comes from, and the camera field. Open **Site & camera** to change them:
- **Planning site** lists your saved sites from **Astrometry Config**, the one in use marked, then this report's site and the linked nights' sites where they are not one of your saved sites (nights at one place are one entry). **Other…** shows fields to type a latitude, longitude and height; **Apply** plans for them once they differ from the site in use.
- The planner opens on your site in use in Astrometry Config, or on this report's site when that has no coordinates. Choosing a site here does not change the site in use in Astrometry Config.
- Below the list, a line names the site each night of the fit used.
- **Camera field** lists this report's field, the linked nights' fields where they differ (from their plate solutions), and **Other…** to type a width and height in arcminutes. The planner opens on this report's field.
- A saved site other than the one in use, and a typed site or camera field, are kept in your settings for every object. Choosing your site in use, or this report's camera field, goes back to the default. This report's and the linked nights' sites and fields are used for this object only.

![Site & camera open: the site planned for, the Planning site list, the line naming each night's site, and the Camera field list](docs/images/manual/ui-follow-up-site-camera.png) ![The Planning site list dropped down: the saved site in use, another saved site, a linked night's site and Other…](docs/images/manual/ui-follow-up-site-list.png)

On the left, the planner plans for the saved site in use; the line below the list shows that this report's night was fitted with that site and a linked night with its own, from its FITS header. On the right, the list offers the two saved sites, the linked night's site and **Other…**. This report's site is not listed again, being the saved site in use. All three are public observatories, used for the example.

Without any site, the predictions are geocentric, without altitude or dark hours.

With one night only, the possible positions come from that night's short arc. Their ellipse is usually larger than the real uncertainty, though the object may also lie outside it. The window says so, and draws them lighter.

##### Searching a later session

**Choose session…** takes the session's folder, or a report folder (`detections_…`) in it. The frames must be prepared and plate-solved, as for detection. A few frames are enough, and no detection is needed. For a folder of images that are not prepared yet, **Prepare and search** prepares them here in the background (with the same conversion and alignment questions as importing), plate-solves one frame with the chosen solver, checks the solution against Gaia stars, and runs the search without changing the session open in the main window. If the frames are already prepared but have no plate solution yet, **Solve and search** runs the plate solve, Gaia check and search. Live progress is shown below the button, and **Stop** cancels the preparation or search (a stopped preparation leaves no working folders; if stopped after preparation finished, the prepared frames are kept). Exposures that still need calibration go through **Prepare Frames…** in the main window first. Once the frames are prepared and solved, the tab says how many frames the predicted path lies in, how uncertain the prediction is there, and what the search covers:
- the prediction's 3σ uncertainty ellipse at the middle frame, widened by 3″;
- the motions it follows: several when the possible orbits move apart during the session, up to 20;
- the number of places tried.

If you select a detection report, SpacePixels uses that report's exposure set. In a session with several reports you can choose a run. **Existing detections** shows nearby measured tracks and any saved designations or catalogue checks. Select a track to compare the sky position, motion and uncertainty against the fitted orbit at the visit's observation times. Tracks are listed by agreement with the orbit, the closest in σ first. When several tracks agree, the panel says the orbit cannot tell them apart: review each one. Use **Review track** to inspect its original report. **Show on timeline** takes you to the session midpoint when it falls within the forecast.

**Run targeted search** adds the frames along the path at every place in the ellipse, as `spacepixels-cli recover` does, and runs the same search at up to four control places beside the region. You can run it whether or not a report track is present. The result is:
- **found** at a signal-to-noise of 5 or more and 2 above every control;
- **possibly found** at 4 and 1 above;
- else **not found**.

The review shows:
- the frames stacked along the motion found, alongside the strongest control at the same scale and stretch;
- the other control stacks with their signal-to-noise;
- the signal over all the searched places, with the best place circled;
- the object measured in up to three sub-stacks along the motion.

**Keep as a recovered night…** keeps a find: a small recovery report (`recovery_<time>`) is written beside the session's frames, holding only this object, and existing reports are not changed. The night is linked to the object, and the orbit is fitted again with it; linking, the planner and the export then treat it like any other night. Its places are the sub-stacks that show the object at a signal-to-noise of 5 or more, when at least two do; else the whole stack's place at the middle frame. After keeping, the tab asks JPL and SkyBoT which known objects lie within 1′ of the find, with no magnitude limit. This can take a minute or two. It then looks the find up in the MPC's Isolated Tracklet File, as **Check MPC ITF…** does for detected objects, which takes a few seconds: a tracklet of that night that matches means someone has reported it already. It asks first when there is no copy of that file, or when the copy is more than a week old. If you skip it, or the services do not answer, **Check known objects and ITF** runs what is missing; later, use the same button in **Linked nights…**.

A known object near the find that moves as it does, or a matching tracklet of that night, keeps the night out of the MPC file. A night that was not checked against the tracklet file can still be exported, with a note beside the file, and an evidence pack names it as not checked.

**Stop** is disabled while SpacePixels saves, links and refits the recovered night. It becomes available during the checks, which you can stop and retry with **Check known objects and ITF**.

Use **Link this track…** to contribute a reviewed report track. When both a track and a targeted candidate are available, the tab gives their positional separation at shared measurement times. Choose the track or the targeted recovery for the fit. SpacePixels checks for overlapping exposures when linking another visit.

The export to the MPC needs:
- at least two such sub-stacks: a night seen only in the whole stack refines the orbit, but is not sent;
- the known objects checked, with none within 1′ moving as the find does. The find might be that object instead. A match with the object's own identification confirms the find and does not count.

A night that does not meet this is left out of the file, with the reason. A possible find is not kept: more frames are needed.

When the prediction is uncertain by more than 3′, the tab refuses with the same words as the command line: run detection on that session and link the object found. **Search the whole ellipse anyway** then searches the whole ellipse, cut to the frames, and says how many places that is. With more places tried the noise peaks are higher, so only a brighter object stands out. When no control place fits beside a region that fills the frames, the best other peak of the same search, away from the find, stands in for the controls.

The bright stars are the 119,625 stars of the HYG database (Hipparcos, Yale Bright Star and Gliese catalogues), bundled with SpacePixels under CC BY-SA 4.0. They are complete to about magnitude 8.

##### Linked nights

Open **Linked nights…** in the planner or Asteroids & Comets to review each visit's UTC range, source report, track ID, identification and the number of measurements used in the fit. The table distinguishes a detection track, a faint mover and a targeted recovery. **MPC ITF** says whether each night was checked against the MPC's Isolated Tracklet File, with the date of the copy used and any matching tracklets of that night. **Open source** shows the original report. **Check known objects and ITF** makes both checks for a recovered night; check a detected night in its own window.

Select a row and choose **Unlink this night…** to remove that visit from the object's linked group. The confirmation lists the visits that will stay linked. The source report stays available. A successful built-in refit updates the timeline and observing windows from the newest observation still used, and saves the new orbit beside the report. If the remaining data need a manual refit, **Refit required** appears until you compute the orbit again.

#### Light curves of moving objects

![The Light curve tab: 2022 QJ95 over 75 frames, corrected with 27 comparison stars, scatter 0.04 mag](docs/images/manual/ui-asteroids-lightcurve.png)

**Light curve**, beside the observations, measures the selected object's light in every frame (the button reads **Cancel light curve** while it runs): a circle of 1.5 FWHM at its position, with the sky from a ring at 3 to 5 FWHM, per second of exposure. The fixed stars are subtracted first (the median of all frames), so a star the object passes does not add its light. Faint and negative values are kept, so a faint object's curve is not pushed up. Comparison stars correct each frame for transparency when at least three can be used. They are chosen by measuring the catalogue's stars and its faint patches on a frame of the session: up to 30 that are not saturated or spoiled, have a signal-to-noise of at least 20 and lie away from the object's path and the edges, spread over their brightness. With fewer than 10, the window fetches Gaia stars to *G* 20 once for a field up to one square degree (on a 0.05 square-degree field this took about 80 seconds) and says so on the curve; without enough the curve is labelled **uncorrected**. Magnitudes are relative, never calibrated. Flagged points are drawn hollow and left out of the summary (median, amplitude between the 5th and 95th percentiles, scatter): too near the edge, saturated, a flux that is not positive, or a shape unlike the object's usual one, which marks a cosmic ray or a blend. A trail longer than the aperture radius is noted but still counted, because at a steady speed it costs every frame the same share of light. **Bins of 2** and **Bins of 4** average consecutive counted frames (their light, not their magnitudes), which lowers the noise of a faint object but smooths away a change faster than a bin; the single frames stay drawn behind them. In a bin of 4, a frame further from the bin's median than four times its own error, or the whole curve's scatter when that is larger (a cosmic ray, a star left behind), is left out of the bin; its tooltip says so. The MPC export combines a sub-stack's frames by the same rule, with the scatter of the sub-stack's own frames. The amplitude leaves out a single point that stands that far out, unless a neighbouring point stands out the same way: a dip over two or more frames stays. The amplitude and scatter need five values. **Save CSV…** writes every frame with its measurement, correction and flags, and with bins also each frame's bin. A dip that lasts a few frames can be in the data rather than the object: compare it with the frames before reading it as the asteroid's rotation. A rotation period needs more than one night and is not searched yet.

The report measures every track and faint mover the same way and draws the curve on its card, with the same bin choice and a CSV in `light_curves/`. It uses only the saved catalogue and its faint patches, so it fetches nothing; on a 60-frame session of 8-megapixel frames its 26 curves added about 7 seconds.

### Star Mask Explorer

![Star Mask Explorer](docs/images/manual/star-mask-explorer.jpg)

**Test Star Mask…** on the Overview (under the star mask settings) shows the star mask exactly as a detection run builds it, in orange over the median stack of your frames. Change the master sigma, grow, minimum pixels and star jitter radius and see how much of the sky is masked; scroll to zoom down to single pixels, and hold **Hold to See the Stack Only** to compare with the stack. **Save to settings** copies only the fields edited in this window, and **Revert** returns to the saved values; other current detection settings are kept. Enter previews a typed value and Escape discards unfinished text. Invalid text is explained beside the controls, and closing discards unapplied changes. The trial controls and Save to settings pause while an application job runs. A deeper mask (lower sigma) hides more faint stars and their noise, but an object crossing a masked area is not detected there.

### Image Stretch

![Image Stretch](docs/images/manual/ui-stretch.png)

Open **Image Stretch…** under **3 Inspect**, or **Open stretch editor…** in a viewer's **Display stretch** section. The editor is a separate resizable window that stays open alongside the viewers. A viewer opens it on the frame currently shown; Main opens it on the selected frame, or the first frame when none is selected. Opening it again brings the same editor forward. Previous/Next navigates the editor without changing the Main table selection or Auto-Tune's frame pool.

The editor compares the original linear frame and the stretched image, with linked zoom/pan, 16-bit histograms and pixel statistics (Min, Max, Median, Mean and Std Dev over the valid image area, leaving out the dark registration border), plus the black and white clipping percentages on the stretched side. The function, parameter sliders and numeric fields change the display immediately in Blink, Preview Frame and Manual Transient Inspection. Changes in those viewers update the editor too. **Reset to Defaults** restores the selected function's parameters; closing the window or **Esc** keeps your stretch settings and releases the editor's preview images. Importing a different session closes the editor. Detection always uses the original linear data; report images retain their separate stretch under Detection Settings → Report Visualization.

**Stretch display** switches between the selected stretch and a linear view. Unticking it disables the function and parameters without resetting them; ticking it restores the same stretch. The shared settings are remembered between sessions. Minimum parameter values still apply the selected algorithm; the checkbox provides the linear view. With stretch off, both editor previews show the linear image.

**Asinh** has two parameters. **Black Point** (0 to 95 %) is the share of the frame's pixels shown as black. About 50 % is the sky level; higher values darken the sky further, which helps to separate a nebula from its background, and near the top they also hide faint stars. **Stretch Strength** (1 to 100) sets how much the faint parts are lifted. Above 50 each step lifts them about 10 % more, so 100 is much stronger than 50: it suits frames with a very wide brightness range, whose sky stays dark at 50. Other frames may just look washed out there.

**Enhance Low** brightens pixels below a chosen percentile **Threshold**, more strongly the fainter they are; **Iterations** repeats the pass. **Enhance High** multiplies brighter pixels above the percentile **Threshold** over the chosen **Iterations**. **Extreme** sets the sky from the 25th–65th percentile band and draws every pixel above sky plus **Threshold** (in sky-noise units) at one bright value: harsh, but useful for making very faint objects stand out while blinking.

**Export stretched copies…** is a separate file operation at the bottom of the editor. Its dialog shows the function, captured parameter values, frame count and `_stretched` destination before **Export** starts. It stretches the entire imported dataset, regardless of the Main selection or **Stretch display**, while preserving the source files. Export is disabled while a processing job or an open Blink holds the main window. Closing the export dialog with **Cancel** writes nothing. Raw colour exposures imported as monochrome are left as they are: **Export stretched copies…** names them and offers **Prepare observing session…** instead.

The editor previews its own current frame with the shared stretch. While it is being drawn, the line above it ends in *rendering…*; it always shows the last frame and stretch you chose, however quickly you change them.

**Show in Preview** shows the editor's current frame in [Preview Frame](#preview-frame), at full resolution and with the same stretch; the editor stays open, and a Preview Frame already open keeps its zoom.

### Detect Iteratively (large datasets)

Runs ordinary detection repeatedly on progressively larger subsets spread across a dataset. You can open it before importing anything. Choose a **Source directory** in the configuration window; the session already open in the main window stays unchanged.

- **Start frames** defaults to 5 and cannot be lower.
- **Increase by** controls how much each pass grows.
- **Maximum frames** caps a pass at that many frames, or at the available count if smaller. Set 0 to include all available frames in the largest pass. The exact maximum is always included: Start 5, Increase 10, Maximum 32 gives passes of 5, 15, 25 and 32 frames.
- **Planned passes** previews the sizes before starting. Each subset includes the first and last frames and prefers even timestamp spacing; otherwise it uses even sequence spacing. Larger subsets are selected afresh and need not contain every frame from smaller passes.

With **Auto-Tune once before the passes** unchecked, the run uses the current Detection Settings, including unsaved edits. For manual tuning, import the dataset normally and use Detection Settings and Preview Frame to experiment, then run iteratively with Auto-Tune disabled. The configuration window includes this reminder.

With Auto-Tune enabled, select its sensitivity and sample limit (at least 5). The calibrated tuner runs once on the chosen dataset; its candidate limit is capped at the largest pass size. Every pass then uses the resulting settings. Tuning does not change the settings editor or the open session. If tuning cannot produce usable settings, the run stops with its explanation before starting the passes.

**Prepare non-ready inputs** creates detection-ready copies when conversion is needed, preserving the originals. **Keep negative pixel values by adding an offset** applies one sequence-wide offset; untick it to clip negative values to zero. With preparation disabled, the folder must already contain detection-ready images. Mixed or inconsistent sequences are rejected; import normally first if you need to choose one exposure group.

Click **Run iterations**. Each pass builds its own master and uses the same analyses and readiness checks as Detect Moving Targets, including variable-star photometry when enabled and ready. Reports, frame counts, quality rejections and photometry refer only to that pass's selected inputs. Pixel buffers are released between passes; choose a maximum appropriate for the image dimensions and available memory.

Results are written in an `iterative_detections_*` folder beside the source files. Its index links each completed report and the selected input list, with observing span, findings and pass outcome. Failed or declined passes are identified, and later passes can continue. Cancel stops further work and preserves completed reports and their index; if nothing finished, the unfinished run folder is removed. Counts are per pass: the same object may appear in several reports. Consolidating those findings into a combined report is a planned enhancement.

### Meteor Watch

Meteor Watch looks through a large number of pictures from a camera that did not move, such as a night of exposures from a tripod during a meteor shower, or from an all-sky camera on a roof. It finds the meteors and other interesting things: satellites, aircraft and flashes. The result is an HTML report with pictures of every finding.

It works apart from the sessions in the rest of this manual. The pictures need no alignment, calibration or plate solving, and nothing is imported. They are only read, never changed.

Meteor Watch reports four kinds of findings:

| Kind | What it looks like | What it often is | At the start |
|---|---|---|---|
| **Streak** | a line in one picture | a meteor | on |
| **Streak track** | a line that goes on over several pictures | a satellite | on |
| **Dotted trail** | a row of dots or dashes | an aircraft with flashing lights | on |
| **Point flash** | a bright point in one picture | a glint from a satellite, or a cosmic ray hitting the sensor | off, because noise often looks the same |

The kind describes the shape. What the object was is a suggestion, and you decide from the pictures.

#### What you need

- **A camera that stood still.** A mount that follows the stars is not supported. The report warns you when the motion of the stars suggests one, or when the recorded times look wrong.
- **One folder with the pictures of the night.** Subfolders are not read. The pictures must have the same size and file type. If the folder holds more than one set, the window names them and offers **Use only the largest set**; the other files stay where they are.
- **JPEG, PNG, BMP, GIF, TIFF or FITS files**, or camera RAW files if you have Siril (see [below](#camera-raw-and-fits-files)). XISF and HEIC files are not read.
- **Correct times.** They come from the camera's EXIF data or the FITS header, and otherwise from the date of the file. SpacePixels uses them to follow the stars from picture to picture.

#### Step by step

1. Open **Meteor Watch ▾ → Analyse frames…** at the top right of the main window.
2. Under **1. Pictures**, choose the **Source folder**. If trees, roofs or lamps are in view, click **Draw…** and [mark them](#leaving-out-trees-roofs-and-lamps) before you go on.
3. Only for camera RAW files: set the **Siril path** under **Camera RAW files**.
4. Under **2. Auto-Tune**, click **Run Auto-Tune**. It searches the whole night, so this step takes the longest. When it has finished, the window opens again with the results.
5. Under **3. Detect**, click **Detect** to write the report. To use another profile, choose it first in the [table of results](#the-auto-tune-results).
6. The message at the end offers **Open report**, **Review suggested areas…** when the report has any, **Try other settings…** and **Close**. **Meteor Watch ▾ → Open last report** opens the latest report again later.

While it works, the progress window shows a picture about every three seconds: the frame being read, what was just found in it, or an event being saved for the report. **Cancel** stops the run and removes what it had written of the report; finished conversions of camera RAW files are kept. You cannot use the rest of SpacePixels until the run ends.

#### Why Auto-Tune takes the longest

In the main window, Auto-Tune measures a sample of the frames, and **Detect Moving Targets** then searches all of them. Meteor Watch chooses its thresholds from how often noise alone looks like a finding. That is rare, about once an hour for the Medium profile, so it takes hours of sky to measure, and Auto-Tune searches the whole night.

It searches at the lowest threshold, 6 σ, and keeps everything it finds. (σ is the noise of the sky: at 6 σ, a finding stands out six times as much as the noise.) A stricter threshold only leaves some of that out. So **Detect** just writes the report, and you can try another profile without a new search.

#### The Auto-Tune results

The line under **Run Auto-Tune** says when it ran, on how many frames, and how many of those were in poor conditions. You see it again whenever you choose this folder.

The table shows four profiles. Each has a target for false alarms, for every kind of finding:

| Profile | False alarms per hour | Clear sky needed to confirm it |
|---|---|---|
| **Low** | 0.25 | 12 hours |
| **Medium** | 1 | 3 hours |
| **High** | 3 | 1 hour |
| **Maximum** | 10 | 18 minutes |

With less clear sky, Auto-Tune raises a threshold only when the false alarms clearly exceed the target, and the window says that it could not confirm the profile.

For each profile you see how many findings the report would list, how many of them are probably noise, and the threshold of each kind. **●** marks the profile in use. After a run, that is the one chosen beside **Apply after run**.

- **Another profile:** select its row and click **Use Selected Profile**, then **Detect**. Selecting alone changes nothing.
- **One kind only:** select its cell and use the button beside it. For example, choose **Streaks** in the Low row and click **Use Its Streaks Only**.
- **Measurements…** shows the measured false alarms per hour and the notes of the run. If **Measure detection sensitivity (+~10 min)** was ticked, it also shows how many artificial meteors, satellite tracks and flashes were found at each brightness. This never changes the thresholds or the findings.

The thresholds of a folder's Auto-Tune belong to that folder. Another folder gets its own, or the ones you set yourself.

**When Detect searches again.** In these cases **Detect** has to search the pictures itself, which takes longer. The line under **3. Detect** gives the reason:

- Auto-Tune has not run on this folder. **Detect** then uses the thresholds under **More settings**.
- The pictures, the areas to leave out, the minimum streak length or the settings for dots changed after Auto-Tune. The thresholds stay in use, but run Auto-Tune again to measure them with the change.
- A threshold is below 6 σ, or the results come from an earlier version of the detector.

#### Leaving out trees, roofs and lamps

**Draw…** beside **Exclusions file** opens a picture from the source folder. Nothing is searched in the areas you mark there.

- **Mark an area:** drag over it. Areas may overlap.
- **Resize it:** drag an edge or a corner.
- **Remove it:** right-click it, or click its ✕ in the list.
- **Look around:** the wheel zooms and a right-drag moves the picture. The slider, **Previous** and **Next** show other pictures, so you can see how far branches move. **Open image…** opens another picture of the same size.

**Save and use** saves the areas as `fixed_camera_excluded_areas.json` in the source folder. They belong to that folder: choosing it again loads them, and another folder has its own areas, or none. To search the whole picture once, clear the **Exclusions file** field. To drop the areas for good, remove them in the drawing window and save.

You can also choose a file of areas yourself, such as one from an earlier report. It is remembered for that source folder until you use another folder. If its areas are for pictures of another size, the drawing window says so and shows the areas saved with the folder.

**Suggested areas.** Where false alarms keep coming back through the night, as from moving branches, the report suggests areas to leave out. **Draw…** shows those of the newest report on this folder as dashed amber boxes, and **Review suggested areas…** at the end of a run opens the same window. Each box says how many findings it would remove, and names the clear trails it would hide.

- Click a box, or **Leave out** in the list, to accept it. It turns red and can be resized like an area you drew.
- **Accept all** takes them all, and **Ignore** puts one aside.
- Nothing is left out until you choose **Save and use**. The Meteor Watch window then opens for another run. If you leave the review without new areas, you are back at the message at the end of the run, where you can still open the report.

A passing cloud gives no suggestion, and many nights have none.

#### The report

Start with **Night highlights**, the clearest trails of the night. **Blink** alternates a trail with the same patch of sky in the pictures before and after, and **Stop** returns to the trail. One crossing can have several event numbers; choose any of them to look at that piece. A strong trail can appear here even in poor conditions.

**Overview** counts and lists every event, also the faint, broken or unusual ones that are not in the highlights. **Searched** says how much of the picture was open sky; trees, roofs and other things that stand still are left out. **Map of all events** shows where they were, with a button for each kind.

Each event has a card with the picture before, the event and the picture after, its time and position, and what it matches. An event over several pictures is shown at one of its clearest pieces, with links to the others.

- **Outlines.** The pictures carry no marks, so you can see the event itself. Move the mouse over a picture to outline it, or set **Outlines** at the top to **Always**.
- **Detected pixels** shows the exact shape that was found, in red. The gaps between dots stay visible.
- **Open full-size viewable copy** opens the whole picture with zoom, the same outlines, and buttons for the next and previous picture with an event.
- **Previous event** and **Next event** step through the cards.

Below the cards are sections you can unfold: **Poor-condition events**, the screening of the pictures, **Suggested exclusions**, Auto-Tune, and the settings of the run. **Theme** and **Text** work as in the detection reports. To share a report, copy its whole folder.

#### How false alarms are kept apart

- **Stars.** The stars move from picture to picture, and SpacePixels learns how, also through a fisheye or other wide lens. A short streak or a row of dots that matches stars in the neighbouring pictures is left out. For a longer trail it compares the light along the line: a real trail is new light, while a row of stars was there before.
- **Doubtful findings.** When only part of the evidence points to stars, a branch or a roof, the finding stays in the report, under **Probably stars or foreground** at the end of its section.
- **Poor conditions.** Findings from pictures with clouds, twilight, a bright sky or few stars go to **Poor-condition events**, with their own counts. When a cloud covers only part of a picture, only the findings that cross it go there.
- **Things that stand still.** Trees, roofs and hot pixels are found from the night itself and left out.

Clouds, branches and stars can still get through. Look at the pictures before you count a meteor.

#### Camera RAW and FITS files

**Camera RAW.** SpacePixels reads CR2, CR3, NEF, NRW, ARW, DNG, ORF, RW2, PEF, RAF and SRW files through [Siril](https://siril.org/) 1.4.0 or newer. Set the **Siril path** to its `siril-cli` program. Without it, RAW files are skipped, and the window says so. RAW files from Fujifilm X-Trans sensors are not supported.

The converted frames are monochrome and half the width and height of the original. **Keep the converted frames** is on at the start, because Auto-Tune and Detect both need them. They are saved in a `prepared_<date>_<time>` folder inside the source folder, about 9 MB each for an 18-megapixel camera; the line under the Siril path gives the expected size. Later runs use them for every RAW file that has not changed, even without Siril. Delete that folder to free the space. The frames are 16-bit FITS files that Siril and other programs also open, but for full-size colour work convert the RAW files in Siril instead.

**FITS.** Monochrome and RGB files are read directly at full size, without Siril, with 16-bit or 32-bit integers or 32-bit or 64-bit floating-point values. All pictures share one brightness scale. SpacePixels takes the time from the header, usually `DATE-OBS`, and the exposure from `EXPTIME` or `EXPOSURE`.

#### Meteor Watch settings

The first three are under **Auto-Tune** and **Camera RAW files** (the third only when the folder has such files); the others are under **More settings**. SpacePixels remembers them between runs, and shows **Custom: …** beside **More settings** when one differs from its usual value. **Reset to defaults** brings the usual values back, with the thresholds of the Auto-Tune profile in use. Every setting has a tooltip, and an ⓘ that explains it in full.

| Setting | Default | What it does |
|---|---|---|
| **Apply after run** | Medium | The profile that is used when Auto-Tune has finished. |
| **Measure detection sensitivity** | on | Puts artificial meteors, satellite tracks and flashes into clear pictures during Auto-Tune, and counts how many are found. Adds about 10 minutes. |
| **Keep the converted frames** | on | For camera RAW files, see above. |
| **Streaks**, **Streak tracks**, **Dotted trails** | on, 6 σ | Switches the kind on or off and sets its threshold. Lower finds fainter events and more noise. |
| **Point flashes** | off, 15 σ | The same for point flashes. |
| **Minimum streak length** | 15 px | Shorter streaks and streak tracks are not reported. |
| **Dots in a dotted trail** | 3 | The fewest dots that make a trail. Under thin cloud or haze, stray dots line up by chance; asking for more dots removes most of those lines, and also aircraft trails with fewer dots. |
| **Chance test for dots** | off | Leaves out dotted trails that the stray dots around them would make by chance. The more stray dots there are, the more dots a trail needs. Try it when a hazy night gives many false dotted trails. |
| **Auto-Tune target** | 0 | False alarms per hour for point flashes, for the next Auto-Tune. 0 uses the target of each profile. |
| **Most events in a frame** | 50 | A picture with more events than this reports none of them and is listed as having too many. It guards against broken pictures, such as one taken while the tripod was knocked. |

#### Files

| Where | File | What it holds |
|---|---|---|
| Source folder | `fixed_camera_auto_tune.json`, `fixed_camera_candidates.json.gz` | the results of the last Auto-Tune, and everything it found; without the second file, **Detect** searches again |
| | `fixed_camera_excluded_areas.json` | the areas to leave out |
| | `prepared_<date>_<time>` | the converted camera RAW frames |
| | `transients_<date>_<time>` | a report, unless you chose an **Output folder** for them |
| Report folder | `transient_report.html` | the report, with its pictures beside it |
| | `transients.json` | the same findings and settings for other programs ([layout](CLI.md#transients)) |
| | `suggested_excluded_areas.json` | the suggested areas |

Every **Detect** makes a new report folder, and earlier reports stay as they are. Keep the original pictures: the report takes its pictures from them.

#### Time, memory and limits

- **Time.** 141 JPEG frames of 1920 × 1280 pixels took 101 seconds for Auto-Tune, without the sensitivity check, and 7 to 8 seconds for a report with 25 events. A 515-frame night of camera RAW files (2604 × 1738 pixels after conversion) took 27 minutes in all with the sensitivity check, of which 10 went into a report with 10,862 events. Both were measured on a computer with 32 processor cores.
- **Memory.** SpacePixels checks the free memory first and asks before it goes on with too little. For 1920 × 1280 frames it wants 1.3 GB, or 1.0 GB without the sensitivity check, and more for larger pictures. The 515-frame night above used up to 4.2 GB. When memory is short, the sensitivity check uses less data or is left out, and the report says so.
- **Picture size.** Complete runs were tested on pictures up to 4.5 megapixels (after conversion, for camera RAW). Larger ones are untested.
- **Camera RAW.** Whole nights were tested with Canon CR2 files. Nikon NEF and Canon CR3 were tested with a few files only, and the other formats not at all.
- **Satellite trains.** Several satellites following each other on the same path can be joined into one long track.

The command line runs the same analysis with `spacepixels-cli transients <folder>`, and has a few more options, such as the offset of a camera clock that was not set to UTC. See [CLI.md](CLI.md#transients).

### Command line

`spacepixels-cli` runs detection and batch workflows without the window. From a Windows installation folder, you can run directly on a single aligned folder without creating a workspace:

```powershell
.\spacepixels-cli.exe detect --folder "C:\astro\session1" --profile "app\config\default_detection_profile.json"
```

From an unpacked Windows archive:

```
bin\spacepixels-cli.bat detect --folder "C:\astro\session1" --profile "config\default_detection_profile.json"
```

On Linux and macOS use `bin/spacepixels-cli`. By default, `detect` runs Auto-Tune at `maximum` (`--auto-tune off|low|medium|high|maximum`), stops on an Auto-Tune error (`--on-auto-tune-error stop|use-profile`), writes the HTML report (`--report html|data|none`, or `--data-only`), follows the profile's faint-mover mode (`--search off|point|trailed|both`), and converts supported non-ready inputs (XISF, `.fz`, 32-bit FITS, signed/scaled 16-bit FITS, and 16-bit RGB colour FITS) to unsigned 16-bit monochrome FITS (`--input-preparation convert|strict`). Raw colour exposures with a `BAYERPAT` header (not `NONE`) are refused and must be debayered first. `--gpu=auto|gpu|cpu` (or `--gpu <mode>`) overrides the saved **First pass compute** policy for the run. Saved Gaia catalogues (`sky_catalogue.json`), known asteroids and comets (`solar_system.json`), plate corrections and excluded areas in the detected folder are automatically picked up. The example profile also runs variable-star photometry and the experimental faint-mover search, which add run time; switch them off in a copy for quicker runs. See [CLI.md](CLI.md) and the [command-line guide in the README](README.md#command-line-utilities) for full options, launcher examples and memory settings; `spacepixels-cli help` lists the accepted commands and arguments.

**Single-session and multi-session workspaces.** `spacepixels-cli init <folder>` creates a workspace for either a single session folder containing images directly or a parent folder whose subfolders are sessions of calibrated frames. With `--site <IAU code>` and no coordinates given, the workspace gets that code's own place looked up from JPL Horizons (or from a saved site with the same code when offline); your own saved site's coordinates are not copied to another code and your settings are not changed. Then `prepare` converts supported inputs to 16-bit monochrome and aligns them with Siril, `solve` plate solves them and fetches the Gaia catalogue, the plate correction and the known asteroids and comets, and `detect` applies the data-quality masks and runs the searches. Standalone pre-screening and inspection commands (`quality`, `tune`, `profile`, `sky` and `sources`) also work directly on a single folder (`--folder`) or a workspace session, and `object --link-reports` writes confirmed multi-night links into each detection report's `linked_nights.json` so **Asteroids & Comets** shows them. Recovered nights can be kept without a board: `recover --object <name> --session <session> --save` saves a clearly found search, and `object <name> --measure <session>@<ra>,<dec>` measures a known sky position directly (a clear centroid at signal-to-noise 5 or more) for single- or two-frame recoveries where the path search cannot run; `identify --object <name>` then checks the known objects as usual. Every command prints a JSON document and skips what is already done. See [CLI.md](CLI.md).

**Evidence packs.** To show linked objects to the people whose data they were found in, or to anyone checking a report, `spacepixels-cli evidence --object <name,...> --out <folder>` (and **Export evidence pack…** in **Asteroids & Comets**) writes a pack: a summary (HTML, and PDF when Edge or Chrome is installed) with the orbits, three 3D orbit views per object (3D perspective, top-down ecliptic and edge-on inclination, with a Find_Orb cross-check overlay and elements comparison when Find_Orb is installed or configured), the nights, how each night was found (for a night found along the orbit: the search from the detected nights alone with its control places, and a fit without that night), the checks made and the reported positions with their offsets from the orbit; the MPC ADES file; for each object, every night's frames stacked on the stars, along the motion and with the static sky subtracted, and an animated GIF per night; an MP4 per object when ffmpeg is installed; and two zips, everything and a small one for e-mail. `export` checks the ADES file against the official schema with `--check-schema`, and sends it to the MPC's test service, never the real one, with `--test-mpc <e-mail>`; the pack lists that test. See [CLI.md](CLI.md#evidence).

**Boards from an AI agent.** An agent that searches your sessions with `spacepixels-cli` can put its candidates in front of you as a board: pictures and blinks with its notes. Open it with **Agent ▾ → Open board…** at the top right of the main window; no session needs to be open, and recent boards are listed in the same menu. Each blink follows the object, detected or predicted, so a real object stays at the ticks in the middle while the stars move. Above the cut-outs, a summary names the original detection (the one the panel was made for), the detections linked to it, the joint orbit and what it is fitted to, and what happened in every other session the orbit falls in (found by the search, not found, or not shown because the orbit is too uncertain there to point at the object), followed by the agent's note. For any panel linked to a detection report, **Open report** opens that HTML report in your browser and **Asteroids & Comets…** opens the report directly in the **Asteroids & Comets** window (pre-selecting that object, or the detected night of the cut-out currently shown alone) without changing whatever is open in the main window. A blink opens as an **overview**: every cut-out, grouped by session, under a heading that says what happened in that session (**Original detection**, **Also detected**, **Found by search**, **Possibly found**, **Not found** or **Prediction**). Click a cut-out, or press Left or Right, to see it alone; ◀ and ▶ step through the cut-outs, and **Show overview** returns. Nothing plays by itself. A cut-out shown alone zooms with the mouse wheel (around the pointer), − and + (or the − and + keys) and **Fit** (F), and moves when you drag it. Under it, its status and a short question say what it shows and what to check, followed by the agent's details. Where the object was not detected, the agent's search along the predicted path may have found it: solid ticks from the left and above mark where it was detected or found (amber when only possibly found), and dashed amber ticks from the right and below mark the orbit's prediction, with a dashed circle for its uncertainty. **Stretch** has sliders for the cut-outs' black and white points, in σ below and above each cut-out's sky, and an **asinh** strength (0 is a straight line, as on the viewers' Asinh scale): for example white at 300σ and asinh 60 shows faint light while bright stars stay visible as discs; **Reset** returns to 2σ below to 8σ above. Mark each panel **Real** (1), **Artefact** (2) or **Unsure** (3), add a comment, and press N for the next unmarked panel. Where you see the object away from the ticks in a cut-out shown alone, click on it: SpacePixels measures the source there and saves its place for that cut-out, ringed in green (a right-click takes it away). The agent can use these places to improve the orbit. A place you click on a panel marked **Real**, in a session the agent's search did not search (for example a panel made with `--no-search`), counts as a confirmed find when the measured source is clear at signal-to-noise 5 or more, so the recovery can be exported; with a fainter or unmeasured click it stays unconfirmed. The marks are saved beside the board at once; tell the agent when you are done, and it reads them. See [Agent boards](CLI.md#agent-boards).

**Asking your own AI agent about a session.** **Agent ▾ → Copy prompt for an agent…** at the top right of the main window writes a prompt to paste into your own AI agent, such as one that runs on your computer, before you ask it something about the open session: why a session has so many false positives, whether a finding is a real moving object, or why a frame was rejected. The prompt does not copy your data. It tells the agent where the running SpacePixels, its command line and this version's documentation are, with their absolute paths (for a development build, the project folder, its built launcher or the Gradle wrapper, and the local documents in the checkout), where the session's frames and latest report are, and what the report found: the frames kept and rejected, the findings of each kind, the faint-mover searches and the settings of the run that differ from the defaults. The agent reads the files itself and can run `spacepixels-cli`, its own tools and its own programs; your agent's own settings decide what it may do without asking you. It answers in its own chat, and when pictures or your marks help, it can show them on a board. The window shows the prompt before you copy it, and you can add to it. It holds your folder paths, so an agent that runs in the cloud sends them to its provider; the observing site is named by its observatory code only. Without an open session, the prompt says so and still points to the command line and the documentation. `spacepixels-cli context` writes the same prompt for a session of a workspace. See [context](CLI.md#context) and, for what the agent should know, [For agents](CLI.md#for-agents).

---

## 8. Detection settings in brief

The **Detection Settings** tab has a list of pages on the left, a search box at the top (Ctrl+F), **Detect Moving Targets** at the top right (Ctrl+D), and **Save**, **Revert** and **Load Defaults** at the bottom. **Detect Moving Targets** stays there on every page, so you can try a changed setting at once.

- **Overview**: Auto-Tune, the most important settings (detection, star mask, star jitter and star width) and the analyses of a run: slow movers, experimental faint movers, anomaly rescue, residual analysis and variable stars, each with a switch and a link to its settings.
- **Detection**: how objects are found in each frame (Streak Detection, with the **Faint Streak Search** switch; switch it off to save time on very large frames, where it can add about a third to the detection time) and which frames are used (Quality Control, with a **Strictness** choice of Lenient, Normal or Strict for leaving out frames that differ from the rest of the session).
- **Moving objects**: how detections are linked into tracks (Track Linking, with **Reject Camera-Fixed Sources** for hot pixels and dust) and the extra searches (Anomaly Detection, Slow Movers, Faint Movers (experimental), Residual Analysis).
- **Variable stars**: the photometry settings.
- **Report**: how images in the report are stretched and animated, whether animations **Even Out Animation Frames** (see [A moving object](#a-moving-object)), and whether the report builds the **Enhanced Stack**. **Auto Stretch Black Sigma** and **White Sigma** have sliders, and a preview under them shows up to three crops with the values as you drag or type them: around the tracks of the last detection run, or, before a run, a quiet patch of sky, a busy star field and the brightest star of a frame in the middle of the session. Under each crop is the share of its pixels drawn black and drawn white; a large black share makes the sky grainy, and a large white share makes stars bloated. The expert setting **Report Style File** chooses a CSS file that each new report gets as its `report-custom.css` (see **Your own report style** under the report); **Clear** gives new reports the built-in styles.

Each page shows its main settings. The fine-tuning settings are expert settings: tick **Show expert settings** under the page list to see them on every page (SpacePixels remembers the choice). A search or **Show only unsaved changes** finds expert settings either way, and a page tells you how many expert settings it hides. Settings that only matter while a feature is on, such as those of the geometric linker, appear when you switch the feature on.

A setting you changed since the last save shows its name in blue; **Show only unsaved changes** lists only those, and the **Reset** button next to a changed setting puts it back to the saved value. **Save** keeps the settings for the next start; **Load Defaults** goes back to the starting settings of SpacePixels.

Residual Analysis settings also accept their profile field names in Search, for example `localActivityClusterRadiusPixels`. Search reveals matching expert settings without changing **Show expert settings**. The familiar labels, Save, Revert and Overview analysis switches keep the same behavior.

Save runs in the background and temporarily disables its button, not the settings fields. You can keep editing: only the values captured when you clicked Save are written, and later edits remain marked unsaved. Revert and each row's Reset use the last successfully saved values. If a save fails, your edits remain available and the error explains which files were saved; correct the problem and retry. Closing SpacePixels waits for queued settings writes without freezing the window.

Changes apply as soon as you make them. A run uses the settings as they are when you start it, so changing a setting during a run does not affect that run. An open Preview Frame follows your changes: it detects each frame with the settings as they are then, and its three per-frame settings are the ones on this tab. Text that is not a number, or is outside a setting's range, stays in the field outlined in red, and the line at the bottom says what to enter, for example *Detection Sigma: enter a number between 1.0 and 20.0*. Save and the runs do not start until it is corrected; SpacePixels shows you the setting instead. Some settings come in pairs: Grow Sigma, for example, cannot be above Detection Sigma. When a change crosses a pair, SpacePixels moves the other setting and says so at the bottom.

In most sessions you only need Auto-Tune and the profile. Change single settings when a report shows a specific problem; the tooltip of each setting explains what it does.

**Review rules…** explains advisory conflicts, including quality-grow thresholds, a star cap too small for photometry, and a limited-readiness amplitude below the ordinary minimum. **Keep settings** leaves these preferences unchanged. **Align listed changes** applies only the changes listed in the dialog, in memory; Save persists them. It does not change star caps, measured jitter or configured annulus factors. Warnings do not stop a run, and the dialog cannot predict whether a particular dataset has enough usable stars, frames or timestamps. The original paired-control adjustments still apply while you edit; rhythm/jump alignment is a legacy GUI policy, not a universal engine requirement.

---

## 9. Tips and troubleshooting

**Too many results, mostly noise.** Use a lower profile (High → Medium → Low). Uncalibrated or very noisy data produces more noise detections; hot pixels that drift with the frames can look like slow movers.

**A known object is missing.**
- Check the Unclassified Transient Inspector: if the object is there, it was detected but not linked into a track.
- Try a higher profile: it accepts more noise detections and uses a shallower star mask.
- Objects that cross bright stars are hidden by the star mask; the Star Mask Explorer shows where.
- Objects that hardly move during the session end up in the median stack and are masked. Use a longer session, or look at the slow-mover candidates.

**Frames were left out.** Quality control rejects blank frames, failed registrations, a frame shifted so far from the others that keeping it would cost every frame 5 % of the sky, and frames much worse than the rest (clouds, wind, focus). The sky and the stars of each frame are measured where every frame has image data, so a frame with a wider black registration border is compared fairly. The report lists every rejected frame and the reason.

**No identification buttons.** Plate-solve one frame (section [3, step 2](#step-2-optional-plate-solve-one-frame)). The buttons that show results **Here** need SpacePixels to be running.

**Something failed.** The error message has a **Copy details** button. It copies the message, the SpacePixels, JTransient and Java versions, and the full error, ready to paste into a bug report. Check the copied text before you share it: an error message can contain the path of your files.

**Out of memory.** Close other programs. If Auto-Tune runs out of memory, lower **Frames Used by Auto-Tune** (Detection Settings → Quality Control, an expert setting). For moving-object detection, use **Detect Iteratively** and set a smaller maximum frame count. Its optional Auto-Tune has a separate sample limit. A Maximum of 0 includes a full-dataset pass and can still require substantial memory.

**Colour frames.** SpacePixels works only on unsigned 16-bit monochrome FITS frames. When importing RGB colour FITS (16-bit or 32-bit), import offers linear conversion to 16-bit monochrome copies in a new `prepared_<timestamp>` folder and imports them; declining keeps the originals untouched without loading a colour session. Raw colour exposures, such as a Seestar's, are one plane with a Bayer pattern: prepare them with **Prepare Frames…**, which calibrates, debayers and registers them.

**Signed 16-bit frames, or pixel values below zero.** SpacePixels reads 16-bit frames as unsigned values (`BZERO` 32768). Frames stored as signed 16 bit (`BZERO` 0) or with other scaling would be read at the wrong brightness level, so import offers to convert them into a new folder. When the conversion finds pixels below zero (frames bias- or dark-subtracted without a pedestal, in signed 16 bit or 32 bit), it asks how to store them. **Add an Offset** (recommended) adds one common offset before the sequence-wide linear scale, keeps normal negative values and leaves registration padding at 0; extreme values follow the separate outlier choice; the report takes the offset off again for the sky brightness. **Set to 0** clips negative values before the common linear conversion and cuts off the low side of the noise; when the sky itself is near zero, most of each frame becomes 0, every frame then looks like a failed registration and detection fails.

---

## Annex: What to avoid when preparing data

The goal of data preparation for SpacePixels is a sequence of individual sub-exposures that are calibrated and star-aligned, and otherwise left as measured. SpacePixels searches for variations across time by comparing physical pixel values from frame to frame. Image processing operations that look appealing for a final stacked astrophoto can corrupt or erase the real astrophysical signals SpacePixels searches for.

Whether you prepare your sub-exposures with Siril, PixInsight (WBPP), DeepSkyStacker, Astro Pixel Processor, or custom scripts, leave out the following operations:

### 1. Per-frame cosmetic filters
- **What to avoid:** Hot and cold pixel detection that looks at each frame on its own (PixInsight CosmeticCorrection with auto-detect, Siril's `find_cosme`), and single-frame outlier removal.
- **Why:** A faint, slow-moving asteroid or a short streak in a single sub-exposure has a profile very similar to an isolated warm or hot pixel. A filter that judges each frame by itself can replace these faint targets with the surrounding background, erasing them before detection starts. Aggressive filtering also leaves small negative pits ("holes") in the background that trigger false transient detections.
- **What to do instead:** Take the hot pixels from the master dark (Siril `-cc=dark`, PixInsight CosmeticCorrection with the master dark), as SpacePixels' own Siril recipe does. Those are fixed positions on the sensor, replaced the same way in every frame, so a mover is touched only in a frame where it falls on one of them. Uncorrected, colour cameras suffer most: debayering spreads each hot pixel into a small blob that Auto-Tune counts as noise, and it then raises **Min Detection Pixels** until faint movers are cut too. SpacePixels still sets aside the defects that remain, which stay at one camera position, before tracking.

### 2. Dark optimization and dark scaling
- **What to avoid:** Dark frame optimization or adaptive dark scaling (for example Siril `-opt` or PixInsight "Optimize dark frames").
- **Why:** Dark scaling multiplies the master dark by a fitted factor to minimize residual noise against the light frame. On modern CMOS sensors with non-linear dark current and amplifier glow signatures, dark scaling leaves hot-pixel remnants and creates artificial non-uniform background patterns.
- **What to do instead:** Use dark exposures taken at the exact same exposure duration and sensor temperature as your light frames, and subtract the master dark directly without scaling.

### 3. Background extraction and per-frame gradient removal
- **What to avoid:** Dynamic background extraction (DBE), automatic background extraction (ABE), GraXpert, or per-frame photometric colour calibration (PCC) applied to individual sub-exposures.
- **Why:** Estimating and subtracting a varying background model from each frame individually alters the relative photometric baseline and local noise floor across the time series. This can disrupt detection thresholds and distort variable-star aperture photometry.
- **What to do instead:** Let SpacePixels measure the natural background and sky noise directly from your linear calibrated exposures.

### 4. Denoising, star removal, sharpening, and deconvolution
- **What to avoid:** AI-based or non-linear smoothing and sharpening filters (NoiseXTerminator, BlurXTerminator, StarNet, RC-Astro tools, wavelet filters, unsharp masks).
- **Why:** These tools suppress faint low-SNR features, alter stellar point-spread functions (PSFs), and invent synthetic smooth textures. SpacePixels' statistical extraction algorithms depend on unaltered sensor noise statistics and natural optical PSFs.

### 5. Comet alignment
- **What to avoid:** Aligning (registering) the sequence on the comet's nucleus instead of on the stars.
- **Why:** Comet alignment holds the comet stationary while trailing every star into lines. SpacePixels relies on a stationary star field to construct a master star mask; trailing the stars across the frame invalidates the star mask and prevents detection.
- **What to do instead:** Always register on the stars. SpacePixels will track moving comets and asteroids against the stationary star background.

### 6. Cropping to the common overlap
- **What to avoid:** Cropping all frames to their common intersection (for example Siril `-framing=min` or an automatic bounding-box crop).
- **Why:** SpacePixels inspects the zero-padded borders created by mount dithering and drift (`-framing=current` in Siril, "Standard Mode" in DeepSkyStacker) to measure tracking stability, distinguish image borders from valid sensor data, and reject false detections along image boundaries. Cropping to the common overlap destroys this boundary information.
- **What to do instead:** Keep the canvas size equal to the reference frame, with zero-filled margins where frames shifted.

### 7. Ringing interpolation filters and drizzle
- **What to avoid:** Lanczos or high-order sinc interpolation kernels during star registration, as well as drizzle resampling.
- **Why:** Lanczos and sinc filters produce negative ringing (dark halos or rings) around bright stars. These rings become high-contrast edges in difference frames, leaking through star masks and triggering false detections. Drizzle resamples data onto a non-uniform fractional grid that perturbs single-frame pixel statistics.
- **What to do instead:** Use standard linear or bilinear interpolation for star alignment.

---

## Annex: Preparing data with Siril

**Prepare with Siril** runs one fixed recipe. The steps in the window are in [Preparing an observing session](#preparing-an-observing-session). This annex explains the options in that recipe. **Preview processing instructions** shows the script before it runs, and the run folder keeps the same instructions.

The aim is a sequence of individual exposures that have been calibrated and aligned, and otherwise left as measured. Detection compares those frames. A stretched, denoised or stacked picture is a different product.

SpacePixels starts `siril-cli` on private copies in a new `spacepixels_prepared_…` folder. Your Siril preferences are neither read nor changed. The original files are not modified.

### What is left out

These operations are absent because each one would rewrite pixels the search compares from frame to frame.

- **Stretch, background extraction, photometric colour calibration, denoising and star removal.**
- **Per-frame cosmetic correction.** A hot pixel and a short trail can look alike, and a filter that judges each frame by itself can fill in a real target. The recipe takes hot pixels only from the master dark (see [Calibrating the lights](#calibrating-the-lights) below).
- **Dark optimization** (`-opt`). Siril would scale the dark to the light. The dark is subtracted as recorded, so it has to belong to the same exposure group as the lights. The group rule is in the preparing section: the full range may differ by up to 2% of the shortest exposure, with a minimum of 0.1 s.
- **Drizzle, comet alignment, and stacking the lights into the detection input.** Drizzle resamples onto a finer grid. Comet alignment holds the comet still and trails the stars. Detection needs the separate registered exposures. An optional reference stack can be written beside them; it is not the sequence that is imported.

### Private settings

Every script starts with `requires 1.4.0`, `set32bits`, compression turned off, and `setcpu` set to at most four threads, and to no more threads than the computer has. Working images stay 32-bit through calibration and registration. Rounding happens once, at the [16-bit handoff](#the-16-bit-sequence) below.

The run folder contains a private `siril.cfg`:

| Setting | Value | Role |
|---|---|---|
| `extension` | `.fit` | Working files are FITS under the name Siril writes |
| `compression` / `enabled` | `false` | The file Siril writes is the file SpacePixels reads back. Compression stays off in the configuration and again at the start of each script |
| `debayer` / `use_bayer_header` | `true` | The Bayer pattern comes from the working file, rather than from a pattern saved in the Siril application |
| `debayer` / `interpolation` | `8` | RCD demosaic in Siril 1.4. This is the method used, whichever demosaic method is selected in the Siril application |
| `mem_mode` | `0` | The memory limit is a fraction of available memory |
| `mem_ratio` | `0.35` | That fraction is 35% |

With **From file metadata**, the Bayer header on the converted working file is left as conversion recorded it. With a camera preset or **Custom**, SpacePixels writes the chosen pattern, row order and offsets onto the converted working copies before calibration. A Seestar preset keeps the file's pattern and offsets, and adds the row order. Originals are not rewritten. Row order changes which pixels are treated as red, green and blue. The preparing section describes those camera controls.

### Conversion

Each folder of exposures is converted on its own, without debayering:

```
convert lights -out=../../converted/lights
```

Darks, flats, biases and dark-flats use the same form. A colour camera RAW file becomes a CFA FITS mosaic. Siril's RAW reader still decodes the camera file, including its black level. Matching calibration folders go through the same conversion, so they stay in that domain. A master made by another program can disagree with that decoding. Prefer the original exposures, or a master produced from them in the same way.

An existing master FITS is not converted again. It is used as the calibration master.

Before Siril reads a FITS working copy, SpacePixels repairs two header forms Siril would drop. A dotted `DATE-OBS` time (`HH.mm.ss`) becomes colon-separated, and quoted `SITELAT` / `SITELONG` values become numeric degrees. Pixel bytes are unchanged. The preparing section describes the check that follows.

### Calibration masters

A folder of bias, dark or dark-flat exposures is stacked as a mean with outlier rejection, without normalization, in 32-bit:

```
stack biases rej 3 3 -nonorm -32b -out=../../masters/biases
```

`rej 3 3` is Siril's mean stack with Winsorized sigma clipping at 3 low and 3 high. The rejection name is left off, and Winsorized is Siril's default for that form. `-nonorm` keeps the measured pedestal. Siril would otherwise scale an additive frame, and the amount removed from the lights would no longer be the bias or dark that was measured.

Flats keep the illumination pattern and divide out the flat's overall brightness:

```
stack pp_flats rej 3 3 -norm=mul -32b -out=../../masters/flats
```

When a flat folder is supplied with a dark-flat, the flats are calibrated with that dark-flat before the stack (`calibrate flats -dark=…`). With no dark-flat, a bias is used (`-bias=…`). Dark optimization is not applied to that step either. Calibration frames are not debayered on their own, so a flat used on a mosaic stays a mosaic.

### Calibrating the lights

Lights are calibrated when a dark, a flat or a bias was supplied. **Colour (Bayer CFA)** is calibrated even without those files, because the mosaic still has to become RGB.

- A dark is subtracted when one was supplied. A separate bias is not subtracted as well: the dark master already contains the bias, and subtracting both would remove it twice. That bias is still applied to the flats when no dark-flat was supplied.
- With a dark, `-cc=dark` replaces the pixels that the master dark shows as hot by the median of their neighbours of the same colour, in every frame. Cold pixels are left alone, Siril's default. Hot pixels vary a little between the dark and the lights, so uncorrected they leave bright and dark spikes, and debayering spreads each one into a small blob. On a 38-frame colour session this replaced about 9,200 pixels per frame. Isolated hot pixels fell from about 57 to 16 per frame and cold pits from 62 to 2. Auto-Tune then chose **Min Detection Pixels** 3 instead of 8, and a faint asteroid became one 28-point track instead of no track.
- With no dark, a bias is subtracted when one was supplied.
- A flat is applied when one was supplied.
- **Colour (Bayer CFA)** adds `-cfa -debayer`. Calibration runs on the mosaic, and `-debayer` then writes RGB with the RCD method from the private configuration. `-cfa` marks the frames as a colour mosaic. With a flat, `-equalize_cfa` also scales the flat's colour channels to one mean, so the flat adds no channel imbalance: a fine checkerboard in the mosaic that debayering turns into correlated noise. It changes the tint of the calibrated lights, which detection does not use. On the same session it lowered the correlation between neighbouring noise pixels from 0.18 to 0.13.
- **Monochrome** lights are not debayered. **Already debayered RGB** lights are not debayered again.

A colour sequence with no dark, flat or bias still runs `calibrate lights -cfa -debayer`. A monochrome or already-RGB sequence with no calibration frames skips `calibrate` and registers the converted lights directly. After calibration the sequence name is `pp_lights`. Without calibration it stays `lights`.

### Registration

```
register pp_lights -2pass
seqapplyreg pp_lights -framing=current -interp=linear
```

`-2pass` selects the reference frame and computes the alignment. `seqapplyreg` writes the moved frames. The names above are for a calibrated colour or calibrated mono sequence; an uncalibrated sequence uses `lights` in both commands.

`-transf=` is omitted, so Siril uses its default transform, a homography: shift, rotation, scale and a small perspective term. That is the transform Siril uses for ordinary registration, including wide fields. A shift-only model would leave field rotation uncorrected. A similarity model (shift, rotation and one scale) is stricter. The recipe stays on the homography. A trail that is straight on the sky and visibly bent in the registered frames is the observation that would justify revisiting that choice.

On a colour image, star positions are measured on the green channel, which is Siril's default. The registered file still contains red, green and blue. Keeping only the green channel would discard the light in the other two, so the recipe does not do that extraction. The three channels are combined in the next step.

`-framing=current` keeps every registered frame the size of the reference frame. Where a frame does not cover that canvas, the margin stays zero. SpacePixels uses those margins to measure drift and to tell image from empty border. `-framing=min` would crop every frame to the common overlap and remove that evidence. Keep the same full canvas when registering outside SpacePixels.

`-interp=linear` places a sub-pixel dither onto the reference grid. Nearest-neighbour leaves that dither as a one-pixel step. Lanczos-4 rings around stars, and those rings would be part of the data detection measures. Drizzle is not used.

### The 16-bit sequence

Siril's registered frames are 32-bit. SpacePixels then writes the sequence detection reads: unsigned 16-bit monochrome FITS in `aligned/`.

- Red, green and blue become one plane by their arithmetic mean, with equal weight. This is a straight average, not a photometric luminance.
- One scale and one offset serve the whole sequence. Frames are not scaled one by one.
- Registration margins that are zero stay zero, including when the offset keeps ordinary negative values.
- For colour lights, `HISTORY` cards record the Bayer interpretation and where each part came from, for example `Bayer row order top-down (ZWO Seestar S30 Pro preset)`. `preparation.json` records the same values as `resolvedCfa`, and the preset as `cameraPreset`.
- Normalized values inside `[-0.5, 1.5]` are stored directly. Values outside that headroom open the dialog in the preparing section: **Clip extremes**, **Preserve all values**, or **Cancel**. Floating-point frames count as 0 to 1, or as ADU when their level shows they hold detector counts (see [Import](#step-1-import-the-frames)).

The detection engine reads 16-bit samples. The 32-bit working files exist so that calibration, registration and this final scale are not rounded at every step.

Source world-coordinate solutions are removed. Registration has moved the pixels, and the old solution is not rewritten to follow them. Plate-solve one prepared frame before catalogue or astrometric work.

Siril can leave out a frame it cannot register. At least three registered frames, each tied to one source exposure, are required. The completion message and `preparation.json` list anything left out.

**Generate a reference stack** adds one stack of the registered frames, with the same rejection and no normalization (`rej 3 3 -nonorm -32b`), stored in `reference/`. That stack is not a detection input.

---

## Annex: Local Stellarium integration

Beside the **Stellarium Web** links, every plate-solved finding in the report has **Stellarium Local** and **Stellarium Local Wide** buttons. Clicking either button slews a running desktop [Stellarium](https://stellarium.org/) installation on your computer to the detection's exact J2000 sky coordinates, UTC timestamp (paused), field of view, and—when available—observing site location.

To let SpacePixels and its reports control your local Stellarium window, enable Stellarium's built-in **Remote Control** plugin once:

1. Start **Stellarium** and open the **Configuration** window (**F2**), then select the **Plugins** tab and choose **Remote Control** in the list on the left. Tick **Load at startup** at the bottom. If it was not ticked before, restart Stellarium once so the plugin loads, then open **F2 → Plugins → Remote Control** again and click **configure**:

   ![Enabling the Remote Control plugin in Stellarium](docs/images/manual/stellarium-remote-control-plugin.jpg)

2. In the **Remote Control Plug-in Configuration** window, tick **Server enabled** and **Enable automatically on startup**, keep **Port Number** at `8090` (with **Access requires authentication** unticked), and click **Save settings**:

   ![Configuring the Remote Control server on port 8090 in Stellarium](docs/images/manual/stellarium-remote-control-config.png)

Once enabled, keep Stellarium open while reviewing a detection report and click **Stellarium Local** (crop FOV) or **Stellarium Local Wide** on any finding card to jump directly to that sky position and moment in Stellarium.

The report normally shows **Commands sent** with **Acceptance is unconfirmed**, because the direct browser connection cannot read Stellarium's reply. Check the Stellarium window to confirm the view. When replies can be read, the report checks that every command was accepted before saying so. The complete request has a **10-second timeout**; a timeout or error restores the button so you can retry. Some commands may already have been applied, so check Stellarium before retrying.

---

## Annex: Scientific references and algorithms

References for methods and standards implemented in SpacePixels and its libraries. Service and catalogue credits are listed in the desktop Acknowledgements window and the [README acknowledgements](README.md#astronomical-services--data-providers). Each entry identifies its contribution; related literature is omitted unless it supplies an additional method used here. Implementation choices and empirical selection thresholds are described in [JTransient's algorithm guide](https://github.com/ppissias/JTransient/blob/main/ALGORITHM.md). The **Acknowledgements** link in the desktop window opens these references alongside the external services and software credits.

### Digital tracking and faint-mover detection

- **Heinze, A. N., Metchev, S., & Trollo, J. (2015).** "Digital Tracking Observations Can Discover Asteroids 10 Times Fainter than Conventional Searches". *AJ*, 150, 125. [doi:10.1088/0004-6256/150/4/125](https://doi.org/10.1088/0004-6256/150/4/125) ([author preprint](https://arxiv.org/abs/1508.01599)).
  Method background for `FaintMoverSearch`: constant-velocity shift-and-stack detection, motion-grid spacing tied to image quality, and checking support in separate time subsets.

The engine's residual preparation, empirical scores and selection rules are described in its algorithm documentation. Published survey sensitivity is not a SpacePixels performance claim. The [investigation archive](https://github.com/ppissias/JTransient/blob/main/docs/research/slow-movers/README.md) keeps experimental alternatives separate from delivered methods.

### Variable-star photometry

- **Honeycutt, R. K. (1992).** "CCD Ensemble Photometry on an Inhomogeneous Set of Exposures". *PASP*, 104, 435–440. [doi:10.1086/133015](https://doi.org/10.1086/133015)
  JTransient's `EnsembleSolver` uses the star-magnitude plus frame-zero-point model for differential light curves, adding robust Cauchy reweighting and spatial transparency planes.
- **Stetson, P. B. (1996).** "On the Automatic Determination of Light-Curve Parameters for Cepheid Variables". *PASP*, 108, 851–876. [doi:10.1086/133808](https://doi.org/10.1086/133808)
  JTransient's `VariabilityScorer` adapts the $J$ statistic to consecutive usable residuals with a magnitude-neighbour noise estimate, alongside excess scatter, when selecting variable-star candidates.
- **Howell, S. B. (1989).** "Two-dimensional aperture photometry: Signal-to-noise ratio of point-source observations and optimal data-extraction techniques". *PASP*, 101, 616–622. [doi:10.1086/132477](https://doi.org/10.1086/132477)
  The sky-background and finite-annulus terms inform `ApertureMeasurer`'s flux errors; JTransient also measures an empirical blank-sky correction. These are background-noise estimates, rather than the complete source-photon/read-noise CCD equation. The code also uses its own fractional-pixel apertures and seeing-based radii; it does not implement Howell's growth-curve correction.

### Astrometry and World Coordinate Systems (WCS)

- **Greisen, E. W., & Calabretta, M. R. (2002).** "Representations of world coordinates in FITS". *A&A*, 395, 1061–1075. [doi:10.1051/0004-6361:20021326](https://doi.org/10.1051/0004-6361:20021326)
  SpacePixels' `WcsCoordinateTransformer` reads reference pixels, coordinate values and CD or PC/CDELT matrices to map image pixels to intermediate coordinates.
- **Calabretta, M. R., & Greisen, E. W. (2002).** "Representations of celestial coordinates in FITS". *A&A*, 395, 1077–1122. [doi:10.1051/0004-6361:20021327](https://doi.org/10.1051/0004-6361:20021327)
  `WcsCoordinateTransformer` uses the TAN (gnomonic) celestial projection for sky annotations, catalogue matching and report coordinates.
- **Shupe, D. L., et al. (2005).** "The SIP Convention for Representing Distortion in FITS Image Headers". *ADASS XIV*, ASP Conf. Ser. 347, 491–495. [Caltech author record](https://authors.library.caltech.edu/records/fqnyw-qdw79)
  `WcsCoordinateTransformer` applies supplied SIP polynomial coefficients, with inverse iteration, in pixel/sky transformations for annotations and report coordinates. See also the [registered SIP specification](https://fits.gsfc.nasa.gov/registry/sip/SIP_distortion_v1_0.pdf).
- **Meeus, J. (1998).** *Astronomical Algorithms*, 2nd ed., Willmann-Bell. [Publisher](https://shopatsky.com/products/astronomical-algorithms-2nd-edition)
  The report's local sidereal-time polynomial and equatorial-to-horizontal conversion follow the conventional formulae described in this reference. Displayed Alt/Az uses UTC as an approximation to UT1, without a full apparent-place or atmospheric-refraction correction.

### Implementation notes

The viewer and report image stretch uses SpacePixels' normalized asinh **intensity** curve in `DisplayStretch`. It is separate from the differential-magnitude calculations above. Maximum-stack slow-mover extraction, faint-streak filtering, robust frame-quality checks, calibrated Auto-Tune and optical-pattern diagnostics use the project implementations documented in the developer and engine guides; the references above identify specific methodological contributions rather than attributing every project heuristic to a paper.
