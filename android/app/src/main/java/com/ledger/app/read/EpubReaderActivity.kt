package com.ledger.app.read

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.MotionEvent
import android.widget.Button
import android.widget.SeekBar
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.readium.r2.shared.publication.Publication
import java.security.MessageDigest

/**
 * Local EPUB reader with device-local reading progress and a table-of-contents menu.
 * Catalogue delivery and entitlement checks remain server responsibilities.
 */
class EpubReaderActivity : FragmentActivity() {

    private lateinit var container: FrameLayout
    private lateinit var status: TextView
    private lateinit var progressText: TextView
    private lateinit var contentsButton: Button
    private lateinit var fontSizeButton: Button
    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private var currentFontScale: Int = 100
    private var currentTheme: Theme = Theme.LIGHT
    private var publication: Publication? = null
    private var navigator: EpubNavigatorFragment? = null
    private var tocLinks: List<Link> = emptyList()
    private var progressKey: String? = null
    private var legacyProgressKey: String? = null

    private var immersiveReadingMode = false
    private var touchStartedInsideReader = false
    private var touchDownX = 0f
    private var touchDownY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)

        if (::container.isInitialized) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val location = IntArray(2)
                    container.getLocationOnScreen(location)

                    touchDownX = event.rawX
                    touchDownY = event.rawY

                    touchStartedInsideReader =
                        event.rawX >= location[0] &&
                        event.rawX <= location[0] + container.width &&
                        event.rawY >= location[1] &&
                        event.rawY <= location[1] + container.height
                }

                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - touchDownX
                    val dy = event.rawY - touchDownY

                    if (
                        touchStartedInsideReader &&
                        dx * dx + dy * dy < 24f * 24f
                    ) {
                        toggleImmersiveReadingMode()
                    }

                    touchStartedInsideReader = false
                }

                MotionEvent.ACTION_CANCEL -> {
                    touchStartedInsideReader = false
                }
            }
        }

        return handled
    }

    private fun toggleImmersiveReadingMode() {
        immersiveReadingMode = !immersiveReadingMode

        toolbar.visibility =
            if (immersiveReadingMode) View.GONE else View.VISIBLE

        val controller =
            WindowInsetsControllerCompat(window, window.decorView)

        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        if (immersiveReadingMode) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = intent?.data
        if (uri == null) {
            showError("No EPUB file was selected.")
            return
        }
        val bookId = intent?.getStringExtra(EXTRA_BOOK_ID)
        val edition = intent?.getStringExtra(EXTRA_EDITION) ?: "full"
        progressKey = makeProgressKey(bookId, edition, uri)
        legacyProgressKey = makeLegacyProgressKey(uri)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(readerBackgroundColor())
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            setBackgroundColor(readerBackgroundColor())
        }
        progressText = TextView(this).apply {
            text = "Reading progress"
            textSize = 14f
            setPadding(8, 8, 8, 8)
        }
        contentsButton = Button(this).apply {
            text = "Contents"
            isEnabled = false
            setOnClickListener { showTableOfContents() }
        }
        toolbar.addView(progressText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(contentsButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        fontSizeButton = Button(this).apply {
            text = "⚙"
            textSize = 20f
            contentDescription = "Reading settings"
            setOnClickListener { showReadingSettings() }
        }
        toolbar.addView(fontSizeButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        status = TextView(this).apply {
            text = "Opening…"
            textSize = 16f
            setPadding(24, 20, 24, 20)
        }
        container = FrameLayout(this).apply {
            id = View.generateViewId()
            setBackgroundColor(readerBackgroundColor())
        }
        root.addView(toolbar)
        root.addView(status, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(container, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        lifecycleScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    val httpClient = DefaultHttpClient()
                    val assetRetriever = AssetRetriever(contentResolver, httpClient)
                    val absoluteUrl = uri.toAbsoluteUrl()
                        ?: error("The selected file could not be accessed.")
                    val asset = assetRetriever.retrieve(absoluteUrl).getOrElse {
                        error("Unable to read this file: ${it.message}")
                    }
                    val parser = DefaultPublicationParser(
                        this@EpubReaderActivity,
                        httpClient,
                        assetRetriever,
                        null
                    )
                    PublicationOpener(parser).open(
                        asset,
                        allowUserInteraction = false
                    ).getOrElse {
                        error("This EPUB could not be opened: ${it.message}")
                    }
                }

                if (!opened.conformsTo(Publication.Profile.EPUB)) {
                    opened.close()
                    error("The selected file is not a supported EPUB publication.")
                }
                publication = opened
                tocLinks = flattenToc(opened.tableOfContents)
                    .ifEmpty { opened.readingOrder }

                val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                currentFontScale = preferences.getInt(FONT_SCALE_KEY, 100).coerceIn(80, 200)
                currentTheme = runCatching {
                    Theme.valueOf(preferences.getString(THEME_KEY, Theme.LIGHT.name) ?: Theme.LIGHT.name)
                }.getOrDefault(Theme.LIGHT)
                val initialLocator = loadSavedLocator()
                val factory = EpubNavigatorFactory(opened)
                supportFragmentManager.fragmentFactory =
                    factory.createFragmentFactory(initialLocator = initialLocator)

                status.visibility = View.GONE
                contentsButton.isEnabled = tocLinks.isNotEmpty()
                supportFragmentManager.commit {
                    setReorderingAllowed(true)
                    replace(
                        container.id,
                        EpubNavigatorFragment::class.java,
                        Bundle(),
                        NAVIGATOR_TAG
                    )
                }
                supportFragmentManager.executePendingTransactions()
                navigator = supportFragmentManager
                    .findFragmentByTag(NAVIGATOR_TAG) as? EpubNavigatorFragment
                applyReaderPreferences()
                observeReadingProgress()
                updateProgress(navigator?.currentLocator?.value)
            } catch (error: Exception) {
                showError(error.message ?: "Unable to open this EPUB.")
            }
        }
    }

    private fun observeReadingProgress() {
        val currentNavigator = navigator ?: return
        lifecycleScope.launch {
            currentNavigator.currentLocator.collect { locator ->
                saveLocator(locator)
                updateProgress(locator)
            }
        }
    }

    private fun saveLocator(locator: Locator) {
        val key = progressKey ?: return
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(key, locator.toJSON().toString())
            .apply()
    }

    private fun loadSavedLocator(): Locator? {
        val key = progressKey ?: return null
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val json = preferences.getString(key, null)
            ?: legacyProgressKey?.let { preferences.getString(it, null) }
            ?: return null
        return runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()
    }

    private fun showReadingSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 12, 28, 8)
        }
        val sizeLabel = TextView(this).apply {
            text = "Text size: $currentFontScale%"
            textSize = 15f
        }
        val seek = SeekBar(this).apply {
            max = 120
            progress = currentFontScale - 80
        }
        fun setFontScale(value: Int) {
            currentFontScale = value.coerceIn(80, 200)
            seek.progress = currentFontScale - 80
            sizeLabel.text = "Text size: $currentFontScale%"
            saveAndApplyReaderPreferences()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) setFontScale(80 + progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })

        val sizeButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        sizeButtons.addView(Button(this).apply {
            text = "A−"
            setOnClickListener { setFontScale(currentFontScale - 10) }
        })
        sizeButtons.addView(Button(this).apply {
            text = "Reset"
            setOnClickListener { setFontScale(100) }
        })
        sizeButtons.addView(Button(this).apply {
            text = "A+"
            setOnClickListener { setFontScale(currentFontScale + 10) }
        })

        val themeLabel = TextView(this).apply {
            text = "Reading theme"
            textSize = 15f
            setPadding(0, 18, 0, 6)
        }
        val themes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun themeButton(label: String, theme: Theme) = Button(this).apply {
            text = label
            tag = theme.name
            setOnClickListener {
                currentTheme = theme
                saveAndApplyReaderPreferences()
                themes.childrenButtons().forEach { button ->
                    button.isSelected = button.tag == theme.name
                }
            }
        }
        themes.addView(themeButton("Light", Theme.LIGHT))
        themes.addView(themeButton("Sepia", Theme.SEPIA))
        themes.addView(themeButton("Dark", Theme.DARK))
        themes.childrenButtons().forEach { it.isSelected = it.tag == currentTheme.name }

        content.addView(sizeLabel)
        content.addView(seek)
        content.addView(sizeButtons)
        content.addView(themeLabel)
        content.addView(themes)
        AlertDialog.Builder(this)
            .setTitle("Reading settings")
            .setView(content)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun LinearLayout.childrenButtons(): List<Button> =
        (0 until childCount).mapNotNull { getChildAt(it) as? Button }

    private fun saveAndApplyReaderPreferences() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putInt(FONT_SCALE_KEY, currentFontScale)
            .putString(THEME_KEY, currentTheme.name)
            .apply()
        applyReaderPreferences()
    }

    private fun readerBackgroundColor(): Int = when (currentTheme) {
        Theme.LIGHT -> AndroidColor.rgb(255, 255, 255)
        Theme.SEPIA -> AndroidColor.rgb(244, 236, 216)
        Theme.DARK -> AndroidColor.rgb(24, 24, 24)
    }

    private fun readerTextColor(): Int = when (currentTheme) {
        Theme.LIGHT, Theme.SEPIA -> AndroidColor.rgb(35, 35, 35)
        Theme.DARK -> AndroidColor.rgb(235, 235, 235)
    }

    private fun applyReaderPreferences() {
        navigator?.submitPreferences(
            EpubPreferences(
                fontSize = currentFontScale / 100.0,
                theme = currentTheme
            )
        )

        // Apply the selected theme to the complete Activity surface, not just EPUB pages.
        // The root background is also drawn behind the transparent status/navigation bars.
        val background = readerBackgroundColor()
        val foreground = readerTextColor()
        root.setBackgroundColor(background)
        toolbar.setBackgroundColor(background)
        container.setBackgroundColor(background)
        progressText.setTextColor(foreground)
        status.setTextColor(foreground)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT

        val lightBars = currentTheme != Theme.DARK
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
    }

    private fun updateProgress(locator: Locator?) {
        val value = locator?.locations?.totalProgression
        progressText.text = if (value != null) {
            "Progress ${(value * 100).toInt().coerceIn(0, 100)}%"
        } else {
            "Reading progress"
        }
    }

    private fun showTableOfContents() {
        val currentNavigator = navigator ?: return
        if (tocLinks.isEmpty()) return
        val titles = tocLinks.mapIndexed { index, link ->
            "${index + 1}. ${link.title?.takeIf { it.isNotBlank() } ?: link.href.toString()}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Table of contents")
            .setItems(titles) { _, which ->
                val selected = tocLinks.getOrNull(which) ?: return@setItems
                currentNavigator.go(selected, animated = false)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun flattenToc(links: List<Link>): List<Link> {
        val result = mutableListOf<Link>()
        fun visit(items: List<Link>) {
            items.forEach { link ->
                result += link
                if (link.children.isNotEmpty()) visit(link.children)
            }
        }
        visit(links)
        return result
    }

    private fun makeProgressKey(bookId: String?, edition: String, uri: Uri): String {
        if (!bookId.isNullOrBlank()) {
            val safeEdition = if (edition == "sample") "sample" else "full"
            return "locator_${bookId.trim()}_$safeEdition"
        }
        return makeLegacyProgressKey(uri)
    }

    private fun makeLegacyProgressKey(uri: Uri): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray(Charsets.UTF_8))
        return "locator_" + bytes.joinToString("") { "%02x".format(it) }
    }

    private fun showError(message: String) {
        status.text = message
        status.setPadding(24, 24, 24, 24)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            publication?.close()
            publication = null
        }
    }

    companion object {
        const val EXTRA_BOOK_ID = "com.ledger.app.read.EXTRA_BOOK_ID"
        const val EXTRA_EDITION = "com.ledger.app.read.EXTRA_EDITION"

        private const val PREFS_NAME = "readium_reading_progress"
        private const val FONT_SCALE_KEY = "epub_font_scale_percent"
        private const val THEME_KEY = "epub_reader_theme"
        private const val NAVIGATOR_TAG = "readium_epub_navigator"
    }
}
