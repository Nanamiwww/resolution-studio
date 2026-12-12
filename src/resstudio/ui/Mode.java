package resstudio.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;

/** One analysis mode of the main window (slanted-edge MTF, line-pair card …). */
abstract class Mode {
    protected final MainFrame app;
    final SelectionHistory selections = new SelectionHistory(this);
    abstract Runnable selectionSnapshot();

    Mode(MainFrame app) { this.app = app; }

    abstract String title();
    /** the column shown on the right */
    abstract JComponent side();
    /** the card under the image (charts) */
    abstract JComponent chartCard();
    /** one line of help under the image */
    abstract String viewerHint();

    void activate() {}
    void deactivate() {}
    /** a new image was loaded; previous selections no longer apply */
    void imageChanged() {}
    /** the displayed frame changed (stack) */
    void frameChanged() {}
    void pixelSizeChanged() {}
    void roiChanged(Rectangle r, boolean finished) {}
    void lineChanged(Line2D.Double l, boolean finished) {}
    void paintOverlay(Graphics2D g, ImageViewer v) {}
    abstract void fillExportMenu(JPopupMenu m);
    abstract void copySummary();
    /** Ctrl+S */
    void save() {}
    void themeChanged() {}
    /** a selection imported from ImageJ */
    void importRect(Rectangle r) {}
}
