package com.ledger.app.read

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.HttpURLConnection
import java.net.URL

data class ReadNewsArticle(
    val title: String,
    val link: String,
    val source: String,
    val published: String,
    val description: String,
    val imageUrl: String = ""
)

object ReadNewsRepository {
    private val feedUrls = mapOf(
        "India" to "https://news.google.com/rss/headlines/section/topic/NATION?hl=en-IN&gl=IN&ceid=IN:en",
        "World" to "https://news.google.com/rss/headlines/section/topic/WORLD?hl=en-IN&gl=IN&ceid=IN:en",
        "Business" to "https://news.google.com/rss/headlines/section/topic/BUSINESS?hl=en-IN&gl=IN&ceid=IN:en",
        "Technology" to "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=en-IN&gl=IN&ceid=IN:en",
        "Sports" to "https://news.google.com/rss/headlines/section/topic/SPORTS?hl=en-IN&gl=IN&ceid=IN:en"
    )

    suspend fun fetch(category: String): List<ReadNewsArticle> = withContext(Dispatchers.IO) {
        val feed = feedUrls[category] ?: return@withContext emptyList()
        val connection = (URL(feed).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "AlignLedger-Read/1.0 (Android RSS reader)")
        }
        try {
            connection.inputStream.use { stream ->
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(stream, "UTF-8")
                val results = mutableListOf<ReadNewsArticle>()
                var insideItem = false
                var title = ""
                var link = ""
                var source = "Google News"
                var published = ""
                var description = ""
                var tag = ""
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT && results.size < 40) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            tag = parser.name
                            if (tag.equals("item", true)) {
                                insideItem = true
                                title = ""; link = ""; source = "Google News"
                                published = ""; description = ""
                            }
                            if (tag.equals("source", true) && insideItem) {
                                source = parser.getAttributeValue(null, "url") ?: "Google News"
                            }
                        }
                        XmlPullParser.TEXT -> if (insideItem) {
                            val value = parser.text?.trim().orEmpty()
                            when (tag.lowercase()) {
                                "title" -> title = value
                                "link" -> link = value
                                "pubdate" -> published = value
                                "description" -> description = value
                                "source" -> source = value.ifBlank { source }
                            }
                        }
                        XmlPullParser.END_TAG -> if (parser.name.equals("item", true)) {
                            if (title.isNotBlank() && link.isNotBlank()) {
                                results += ReadNewsArticle(title, link, source, published, description)
                            }
                            insideItem = false
                            tag = ""
                        }
                    }
                    event = parser.next()
                }
                results
            }
        } finally {
            connection.disconnect()
        }
    }
}
