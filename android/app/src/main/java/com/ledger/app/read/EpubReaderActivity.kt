package com.ledger.app.read

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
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
    private var publication: Publication? = null
    private var navigator: EpubNavigatorFragment? = null
    private var tocLinks: List<Link> = emptyList()
    private var progressKey: String? = null
    private var legacyProgressKey: String? = null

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

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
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
        status = TextView(this).apply {
            text = "Opening EPUB…"
            textSize = 16f
            setPadding(24, 20, 24, 20)
        }
        container = FrameLayout(this).apply { id = View.generateViewId() }
        root.addView(toolbar)
        root.addView(status, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(container, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        if (savedInstanceState != null) {
            // Keep the existing single-instance behavior during Activity recreation.
            finish()
            return
        }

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
        private const val NAVIGATOR_TAG = "readium_epub_navigator"
    }
}
