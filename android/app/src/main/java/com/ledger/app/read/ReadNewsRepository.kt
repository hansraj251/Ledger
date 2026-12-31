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
    private val topics = mapOf(
        "India" to "NATION",
        "World" to "WORLD",
        "Business" to "BUSINESS",
        "Technology" to "TECHNOLOGY",
        "Sports" to "SPORTS"
    )

    suspend fun fetch(category: String, countryCode: String = "IN", languageCode: String = "en"): List<ReadNewsArticle> =
        withContext(Dispatchers.IO) {
            val topic = topics[category] ?: return@withContext emptyList()
            val country = countryCode.uppercase().ifBlank { "IN" }
            val language = languageCode.lowercase().ifBlank { "en" }
            val feed = "https://news.google.com/rss/headlines/section/topic/$topic?hl=$language-$country&gl=$country&ceid=$country:$language"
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