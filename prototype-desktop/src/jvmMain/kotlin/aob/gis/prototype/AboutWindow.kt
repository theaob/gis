package aob.gis.prototype

import aob.gis.prototype.FeaturePanel.Companion.LINE
import aob.gis.prototype.FeaturePanel.Companion.MUTED
import aob.gis.prototype.FeaturePanel.Companion.PANEL
import aob.gis.prototype.FeaturePanel.Companion.TEXT
import aob.gis.prototype.FeaturePanel.Companion.button
import aob.gis.prototype.FeaturePanel.Companion.label
import aob.gis.prototype.FeaturePanel.Companion.stack
import org.w3c.dom.Element
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Desktop
import java.awt.Dialog
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Window
import java.awt.event.KeyEvent
import java.io.IOException
import java.net.URI
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.KeyStroke
import javax.swing.WindowConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Shows the version and the terms, as on the web page, and returns when the user closes it. */
internal fun showAbout(owner: Window?) {
    val dialog = JDialog(owner, "About The AoB's GIS", Dialog.ModalityType.APPLICATION_MODAL)
    val title = JPanel(BorderLayout(16, 0)).apply {
        background = PANEL
        add(JLabel(LogoIcon(72)), BorderLayout.WEST)
        add(
            stack(
                label("The AoB's GIS", TEXT).apply { font = font.deriveFont(Font.BOLD, 22f) },
                label(loadResource("/version.txt").decodeToString(), MUTED),
                gap = 2,
            ).apply { border = BorderFactory.createEmptyBorder(12, 0, 0, 0) },
        )
    }
    val links = LINKS.map { (name, address) -> link(name, address) }
    val close = JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
        background = PANEL
        add(button("Close") { dialog.dispose() })
    }
    dialog.contentPane = stack(
        title,
        paragraph("A map for command and control, on the desktop and in the browser, made with a pure Kotlin library."),
        paragraph(
            "© 2026 Onur Baykal. Free for personal use, study, teaching, academic research and charity work. Commercial and " +
                "government use, military use included, need written permission first.",
        ),
        stack(*links.toTypedArray(), gap = 4),
        close,
        gap = 14,
    ).apply {
        border = BorderFactory.createEmptyBorder(22, 24, 8, 24)
    }
    dialog.rootPane.registerKeyboardAction(
        { dialog.dispose() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW,
    )
    dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
    dialog.isResizable = false
    dialog.pack()
    dialog.setLocationRelativeTo(owner)
    dialog.isVisible = true
}

private const val REPOSITORY = "https://github.com/theaob/gis"

private val LINKS = listOf(
    "Web page" to "https://theaob.github.io/gis/",
    "Source code" to REPOSITORY,
    "License" to "$REPOSITORY/blob/main/LICENSE.md",
    "Software and data from others" to "$REPOSITORY/blob/main/THIRD-PARTY-NOTICES.txt",
)

private fun paragraph(words: String) = JTextArea(words).apply {
    background = PANEL
    foreground = TEXT
    font = label("", TEXT).font
    isEditable = false
    isFocusable = false
    lineWrap = true
    wrapStyleWord = true
    // Its height follows from its width, which the layout would only know after it has asked for the height.
    setSize(TEXT_WIDTH, Short.MAX_VALUE.toInt())
}

private const val TEXT_WIDTH = 420

/** A button that looks like a link, so that the keyboard reaches it. */
private fun link(name: String, address: String) = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
    background = PANEL
    add(JButton(name).apply {
        foreground = Color(0x80E0FF)
        font = label("", TEXT).font
        toolTipText = address
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        isContentAreaFilled = false
        isFocusPainted = false
        border = BorderFactory.createMatteBorder(0, 0, 1, 0, LINE)
        // Shows where the keyboard is.
        addChangeListener { foreground = if (isFocusOwner) Color(0xFFD166) else Color(0x80E0FF) }
        addActionListener {
            // Without a browser, the user can still copy the address.
            if (!openInBrowser(address)) JOptionPane.showInputDialog(this, "The browser could not be opened. The address is:", address)
        }
    })
}

private fun openInBrowser(address: String): Boolean = try {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(URI(address))
    } else {
        ProcessBuilder("xdg-open", address).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }
    true
} catch (_: IOException) {
    false
}

/** The logo without its tile, for dark areas, as wide and high as [size]. */
internal class LogoIcon(private val size: Int) : Icon {
    override fun getIconWidth() = size
    override fun getIconHeight() = size

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val canvas = graphics.create() as Graphics2D
        canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        canvas.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        canvas.translate(x, y)
        canvas.scale(size / FILE_SIZE, size / FILE_SIZE)
        for ((color, shape) in SHAPES) {
            canvas.color = color
            canvas.fill(shape)
        }
        canvas.dispose()
    }

    private companion object {
        /** The width and height of the drawing in the file. */
        const val FILE_SIZE = 64.0

        val SHAPES = loadResource("/mark-on-dark.svg").inputStream().use { file ->
            val paths = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("path")
            (0 until paths.length).map { paths.item(it) as Element }.map { Color.decode(it.getAttribute("fill")) to parsePath(it.getAttribute("d")) }
        }
    }
}
