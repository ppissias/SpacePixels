/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.report;

/**
 * What another report page takes from the detection report, so that both look and work alike: the styles (colour roles,
 * panels, scrolling tables, the toolbar, folded groups, picture layers), the script behind the toolbar, the layer
 * buttons and the folded groups, and the theme and text size controls. The browser remembers the theme and text size
 * once for all report pages. A page writes the styles and script into its own folder, followed by its own rules.
 */
public final class SharedReportPage {

    /** Applies the remembered theme and text size before the page is drawn; belongs in the page's head. */
    public static final String REMEMBERED_APPEARANCE = DetectionReportDocumentWriter.REMEMBERED_APPEARANCE;

    /** The theme and text size controls of the toolbar. */
    public static final String APPEARANCE_CONTROLS =
            "<label class='report-speed-control'>Theme <select id='report-theme' title='Colours of this page; pictures keep their own'>"
            + "<option value='dark'>Dark</option><option value='light'>Light</option></select></label>"
            + "<label class='report-speed-control'>Text <select id='report-text-size' title='Size of the text and controls; pictures keep their size'>"
            + "<option value='small'>Small</option><option value='normal' selected>Normal</option>"
            + "<option value='large'>Large</option><option value='x-large'>Extra large</option></select></label>";

    private SharedReportPage() {
    }

    /** The shared styles, followed by the page's own rules. */
    public static String style(String ownRules) {
        return ReportAssets.sharedStyle() + ownRules;
    }

    /**
     * The shared scripts, followed by the page's own. A failure in one stops only that one.
     *
     * @param ownName the name of the page's script, for the message of a failure
     * @param ownScript the page's script
     * @return the page's script file
     */
    public static String script(String ownName, String ownScript) {
        StringBuilder script = new StringBuilder(ReportAssets.sharedScript());
        ReportAssets.appendScript(script, ownName, ownScript);
        return script.toString();
    }
}
