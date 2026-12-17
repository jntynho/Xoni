package com.example.network

import android.util.Log
import com.example.util.BoundedTtlCache
import com.example.util.CentralCacheRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

data class OnlyhavenCreator(
    val id: String,
    val name: String,
    val displayName: String,
    val service: String,
    val profileUrl: String,
    val avatarUrl: String,
    val headerUrl: String,
    val postCount: Int = 0,
    val videoCount: Int = 0,
    val imageCount: Int = 0,
    val favoritedCount: Int = 0,
    val savedAt: Long = System.currentTimeMillis(),
    val gender: String = ""
)

data class OnlyhavenMediaItem(
    val id: String,
    val sha256: String,
    val kind: String, // "image", "gif", or "video"
    val mimeType: String,
    val originalFilename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val thumbnailUrl: String,
    val originalUrl: String,
    val postCaption: String? = null,
    val postId: String = "",
    val publishedAt: Long = 0L,
    val postAttachments: List<OnlyhavenMediaItem> = emptyList()
) {
    val isMultiMedia: Boolean get() = postAttachments.size > 1
    val totalAttachmentsCount: Int get() = if (postAttachments.isNotEmpty()) postAttachments.size else 1
}

data class OnlyhavenSavedPost(
    val id: String,
    val mediaItem: OnlyhavenMediaItem,
    val creatorId: String = "",
    val creatorName: String = "",
    val creatorDisplayName: String = "",
    val creatorService: String = "",
    val creatorAvatarUrl: String = "",
    val savedAt: Long = System.currentTimeMillis()
)

enum class OnlyhavenSortMode(val apiValue: String, val displayName: String) {
    POPULARITY("bookmarked", "Popularity"),
    DATE_INDEXED("indexed", "Date Indexed"),
    DATE_UPDATED("updated", "Date Updated"),
    ALPHABETICAL("name", "Alphabetical"),
    BY_SERVICE("service", "By Service"),
    DM_COUNT("dm_count", "DM Count"),
    POST_COUNT("post_count", "Post Count")
}

enum class OnlyhavenCreatorPostSortMode(val apiValue: String, val displayName: String) {
    BEST_MATCH("relevance", "Best match"),
    MOST_RECENT("recent", "Most recent"),
    OLDEST("oldest", "Oldest"),
    IMPORT_DATE("imported", "Import date"),
    MOST_POPULAR("popular", "Most popular"),
    MOST_ATTACHMENTS("attachments", "Most attachments"),
    VIDEO_LENGTH("videos", "Video length")
}

enum class OnlyhavenDisplayMode(val apiValue: String, val displayName: String) {
    COLLAGES("collages", "Collages"),
    SEPARATE("separate", "Separate")
}

enum class OnlyhavenServiceFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Services"),
    ONLYFANS("onlyfans", "OnlyFans"),
    FANSLY("fansly", "Fansly"),
    CANDFANS("candfans", "CandFans")
}

enum class OnlyhavenGenderFilter(val apiValue: String, val displayName: String) {
    WOMAN("woman", "Woman"),
    ALL("all", "All"),
    MAN("man", "Man"),
    TRANS("trans", "Trans"),
    COUPLE("couple", "Couple"),
    OTHER("other", "Other")
}

enum class OnlyhavenPostMediaFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Media"),
    IMAGES("image", "Images"),
    VIDEOS("video", "Videos"),
    GIFS("gif", "GIFs")
}

data class OnlyhavenGlobalPost(
    val mediaItem: OnlyhavenMediaItem,
    val creatorId: String,
    val creatorName: String,
    val creatorDisplayName: String,
    val creatorService: String,
    val creatorAvatarUrl: String,
    val creatorProfileUrl: String
) {
    val postId: String get() = mediaItem.postId.ifEmpty { mediaItem.id }
    val attachmentCount: Int get() = mediaItem.totalAttachmentsCount

    fun toCreator(): OnlyhavenCreator {
        val safeService = creatorService.ifBlank { "onlyfans" }
        val safeName = creatorName.ifBlank { creatorDisplayName.ifBlank { creatorId } }
        return OnlyhavenCreator(
            id = creatorId,
            name = safeName,
            displayName = creatorDisplayName.ifBlank { safeName },
            service = safeService,
            profileUrl = creatorProfileUrl.ifBlank {
                if (creatorId.isNotBlank()) "https://cum.st/creators/$safeService/$creatorId?display=collages" else ""
            },
            avatarUrl = creatorAvatarUrl,
            headerUrl = if (creatorId.isNotBlank()) {
                "https://img.cum.st/creator/$safeService/$creatorId/header.webp"
            } else ""
        )
    }
}

object OnlyhavenScraper {
    private const val TAG = "OnlyhavenScraper"
    private const val API_BASE = "https://cum.st/api/v1/creators"
    private const val POSTS_API = "https://cum.st/api/v1/posts"
    const val WEB_BASE_URL = "https://cum.st"
    private const val WEB_BASE = WEB_BASE_URL
    private const val IMG_BASE = "https://img.cum.st"
    private const val MEDIA_BASE = "https://cdn.cum.st/media"
    const val DEFAULT_GENDER = "woman"

    private val scraperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val creatorsCache = BoundedTtlCache<String, List<OnlyhavenCreator>>(
        maxEntries = 32,
        ttlMs = 5L * 60L * 1000L
    )
    private val postsCache = BoundedTtlCache<String, List<OnlyhavenGlobalPost>>(
        maxEntries = 32,
        ttlMs = 3L * 60L * 1000L
    )
    private val creatorMediaCache = BoundedTtlCache<String, List<OnlyhavenMediaItem>>(
        maxEntries = 48,
        ttlMs = 5L * 60L * 1000L
    )

    private val inFlightCreators = ConcurrentHashMap<String, Deferred<List<OnlyhavenCreator>>>()
    private val inFlightPosts = ConcurrentHashMap<String, Deferred<List<OnlyhavenGlobalPost>>>()
    private val inFlightCreatorMedia = ConcurrentHashMap<String, Deferred<List<OnlyhavenMediaItem>>>()

    private val isoDateFormatters: ThreadLocal<List<SimpleDateFormat>> = ThreadLocal.withInitial {
        listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        ).map { pattern ->
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    init {
        CentralCacheRegistry.registerClearable {
            clearMemoryCache()
        }
    }

    fun clearMemoryCache() {
        creatorsCache.clear()
        postsCache.clear()
        creatorMediaCache.clear()
    }

    private suspend fun <T> coalesceInFlight(
        map: ConcurrentHashMap<String, Deferred<T>>,
        key: String,
        block: suspend () -> T
    ): T {
        val existing = map[key]
        if (existing != null && existing.isActive) {
            return existing.await()
        }
        val deferred = scraperScope.async { block() }
        val prev = map.putIfAbsent(key, deferred)
        if (prev != null && prev.isActive) {
            deferred.cancel()
            return prev.await()
        }
        if (prev != null) {
            map[key] = deferred
        }
        deferred.invokeOnCompletion {
            map.remove(key, deferred)
        }
        return deferred.await()
    }

    private fun JSONObject?.optCleanString(key: String, fallback: String = ""): String {
        if (this == null || !has(key) || isNull(key)) return fallback
        val value = optString(key, fallback)
        return if (value.equals("null", ignoreCase = true)) fallback else value
    }

    internal fun buildCreatorsUrl(
        page: Int = 1,
        limit: Int = 50,
        query: String = "",
        sort: String = "bookmarked",
        gender: String = DEFAULT_GENDER,
        service: String = ""
    ): String {
        val cleanQuery = query.trim()
        val offset = (page - 1).coerceAtLeast(0) * limit
        val urlBuilder = StringBuilder(API_BASE)
        urlBuilder.append("?o=").append(offset)
        urlBuilder.append("&n=").append(limit)
        val cleanGender = gender.trim().lowercase()
        if (cleanGender.isNotEmpty() && cleanGender != "all") {
            urlBuilder.append("&gender=").append(URLEncoder.encode(cleanGender, "UTF-8"))
        }
        val cleanService = service.trim().lowercase()
        if (cleanService.isNotEmpty() && cleanService != "all") {
            urlBuilder.append("&service=").append(URLEncoder.encode(cleanService, "UTF-8"))
        }
        if (sort.isNotBlank()) {
            urlBuilder.append("&sort=").append(URLEncoder.encode(sort.trim(), "UTF-8"))
        }
        if (cleanQuery.isNotEmpty()) {
            urlBuilder.append("&q=").append(URLEncoder.encode(cleanQuery, "UTF-8"))
        }
        return urlBuilder.toString()
    }

    internal fun buildPostsUrl(
        page: Int = 1,
        limit: Int = 40,
        query: String = "",
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        service: String = "",
        gender: String = DEFAULT_GENDER,
        media: String = ""
    ): String {
        val cleanQuery = query.trim()
        val offset = (page - 1).coerceAtLeast(0) * limit
        val urlBuilder = StringBuilder(POSTS_API)
        urlBuilder.append("?o=").append(offset)
        urlBuilder.append("&n=").append(limit)
        urlBuilder.append("&compact=1")
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        urlBuilder.append("&sort=").append(URLEncoder.encode(cleanSort, "UTF-8"))
        val cleanService = service.trim().lowercase()
        if (cleanService.isNotEmpty() && cleanService != "all") {
            urlBuilder.append("&service=").append(URLEncoder.encode(cleanService, "UTF-8"))
        }
        val cleanGender = gender.trim().lowercase()
        if (cleanGender.isNotEmpty() && cleanGender != "all") {
            urlBuilder.append("&gender=").append(URLEncoder.encode(cleanGender, "UTF-8"))
        }
        val cleanMedia = media.trim().lowercase()
        if (cleanMedia.isNotEmpty() && cleanMedia != "all") {
            urlBuilder.append("&media=").append(URLEncoder.encode(cleanMedia, "UTF-8"))
        }
        if (cleanQuery.isNotEmpty()) {
            urlBuilder.append("&q=").append(URLEncoder.encode(cleanQuery, "UTF-8"))
        }
        return urlBuilder.toString()
    }

    internal fun buildCreatorPostsUrl(
        service: String,
        creatorId: String,
        page: Int = 1,
        limit: Int = 40,
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue
    ): String {
        val offset = (page - 1).coerceAtLeast(0) * limit
        val cleanService = service.trim().lowercase().ifEmpty { "onlyfans" }
        val cleanId = creatorId.trim()
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        return "$WEB_BASE/api/v1/$cleanService/user/$cleanId/posts?o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
    }

    suspend fun getCreators(
        page: Int = 1,
        query: String = "",
        sort: String = "bookmarked",
        gender: String = DEFAULT_GENDER,
        service: String = ""
    ): List<OnlyhavenCreator> {
        val requestUrl = buildCreatorsUrl(
            page = page,
            limit = 50,
            query = query,
            sort = sort,
            gender = gender,
            service = service
        )
        creatorsCache.get(requestUrl)?.let { return it }

        return coalesceInFlight(inFlightCreators, requestUrl) {
            creatorsCache.get(requestUrl)?.let { return@coalesceInFlight it }

            Log.d(TAG, "Fetching Onlyhaven API: $requestUrl")
            val referer = if (gender.equals(DEFAULT_GENDER, ignoreCase = true)) {
                "$WEB_BASE/creators?cgender=woman"
            } else {
                "$WEB_BASE/creators"
            }
            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to referer
            )

            val jsonStr = NetworkClient.getHtml(requestUrl, headers)
            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val creatorsArray = jsonObject.optJSONArray("creators") ?: return@coalesceInFlight emptyList()
            val creators = ArrayList<OnlyhavenCreator>(creatorsArray.length())

            for (i in 0 until creatorsArray.length()) {
                val item = creatorsArray.optJSONObject(i) ?: continue
                val id = item.optCleanString("id")
                val name = item.optCleanString("name")
                val displayName = item.optCleanString("displayName", name).ifEmpty { name }
                val itemService = item.optCleanString("service", "onlyfans").ifEmpty { "onlyfans" }
                val updated = item.optLong("updated", 0L)
                val postCount = item.optInt("postCount", 0)
                val videoCount = item.optInt("videoCount", 0)
                val imageCount = item.optInt("imageCount", 0)
                val itemGender = item.optCleanString("gender")

                val profileUrl = "$WEB_BASE/creators/$itemService/$id?display=collages"
                val avatarUrl = if (updated > 0) {
                    "$IMG_BASE/creator/$itemService/$id/avatar.webp?v=$updated"
                } else {
                    "$IMG_BASE/creator/$itemService/$id/avatar.webp"
                }
                val headerUrl = if (updated > 0) {
                    "$IMG_BASE/creator/$itemService/$id/header.webp?v=$updated"
                } else {
                    "$IMG_BASE/creator/$itemService/$id/header.webp"
                }

                creators.add(
                    OnlyhavenCreator(
                        id = id,
                        name = name,
                        displayName = displayName,
                        service = itemService,
                        profileUrl = profileUrl,
                        avatarUrl = avatarUrl,
                        headerUrl = headerUrl,
                        postCount = postCount,
                        videoCount = videoCount,
                        imageCount = imageCount,
                        gender = itemGender
                    )
                )
            }
            if (creators.isNotEmpty()) {
                creatorsCache.put(requestUrl, creators)
            }
            creators
        }
    }

    suspend fun getGlobalPosts(
        page: Int = 1,
        limit: Int = 40,
        query: String = "",
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        service: String = "",
        gender: String = DEFAULT_GENDER,
        media: String = ""
    ): List<OnlyhavenGlobalPost> {
        val requestUrl = buildPostsUrl(
            page = page,
            limit = limit,
            query = query,
            sort = sort,
            service = service,
            gender = gender,
            media = media
        )
        postsCache.get(requestUrl)?.let { return it }

        return coalesceInFlight(inFlightPosts, requestUrl) {
            postsCache.get(requestUrl)?.let { return@coalesceInFlight it }

            Log.d(TAG, "Fetching Onlyhaven global posts API: $requestUrl")
            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "$WEB_BASE/posts"
            )
            val jsonStr = NetworkClient.getHtml(requestUrl, headers)
            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val postsArray = jsonObject.optJSONArray("posts") ?: return@coalesceInFlight emptyList()
            val cleanMedia = media.trim().lowercase()
            val results = ArrayList<OnlyhavenGlobalPost>(postsArray.length())

            for (i in 0 until postsArray.length()) {
                val postObj = postsArray.optJSONObject(i) ?: continue
                val parsed = parseGlobalPostObject(postObj) ?: continue
                val matched = when (cleanMedia) {
                    "video" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstVid = atts.firstOrNull { it.kind.equals("video", ignoreCase = true) }
                        firstVid?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    "gif" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstGif = atts.firstOrNull {
                            it.kind.equals("gif", ignoreCase = true) ||
                                it.mimeType.contains("gif", ignoreCase = true) ||
                                it.originalFilename.endsWith(".gif", ignoreCase = true)
                        }
                        firstGif?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    "image" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstImg = atts.firstOrNull { it.kind.equals("image", ignoreCase = true) }
                        firstImg?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    else -> parsed
                }
                if (matched != null) {
                    results.add(matched)
                }
            }
            if (results.isNotEmpty()) {
                postsCache.put(requestUrl, results)
            }
            results
        }
    }

    internal fun parseGlobalPostObject(post: JSONObject): OnlyhavenGlobalPost? {
        val mediaItem = parsePostObject(post) ?: return null
        val creatorObj = post.optJSONObject("creator")
        val service = creatorObj.optCleanString("service").takeIf { it.isNotBlank() }
            ?: post.optCleanString("service").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorService").takeIf { it.isNotBlank() }
            ?: "onlyfans"
        val creatorId = creatorObj.optCleanString("id").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorId").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creator_id").takeIf { it.isNotBlank() }
            ?: post.optCleanString("user").takeIf { it.isNotBlank() }
            ?: ""
        val creatorName = creatorObj.optCleanString("name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorName").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creator_name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("username").takeIf { it.isNotBlank() }
            ?: creatorId
        val creatorDisplayName = creatorObj.optCleanString("displayName").takeIf { it.isNotBlank() }
            ?: creatorObj.optCleanString("display_name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorDisplayName").takeIf { it.isNotBlank() }
            ?: post.optCleanString("displayName").takeIf { it.isNotBlank() }
            ?: creatorName
        val updated = creatorObj?.optLong("updated", 0L) ?: 0L
        val avatarUrl = if (creatorId.isNotBlank()) {
            if (updated > 0L) {
                "$IMG_BASE/creator/$service/$creatorId/avatar.webp?v=$updated"
            } else {
                "$IMG_BASE/creator/$service/$creatorId/avatar.webp"
            }
        } else ""
        val profileUrl = if (creatorId.isNotBlank()) {
            "$WEB_BASE/creators/$service/$creatorId?display=collages"
        } else ""

        return OnlyhavenGlobalPost(
            mediaItem = mediaItem,
            creatorId = creatorId,
            creatorName = creatorName,
            creatorDisplayName = creatorDisplayName,
            creatorService = service,
            creatorAvatarUrl = avatarUrl,
            creatorProfileUrl = profileUrl
        )
    }

    suspend fun getCreatorMedia(
        service: String = "onlyfans",
        creatorId: String = "",
        creatorName: String = "",
        page: Int = 1,
        limit: Int = 40,
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        profileUrl: String = ""
    ): List<OnlyhavenMediaItem> {
        if (profileUrl.contains("pawchive.pw", ignoreCase = true) ||
            PawchiveScraper.isPawchiveService(service)
        ) {
            return PawchiveScraper.getCreatorMedia(
                service = service,
                creatorId = creatorId,
                page = page
            )
        }
        val offset = (page - 1).coerceAtLeast(0) * limit
        val cleanService = service.trim().lowercase().ifEmpty { "onlyfans" }
        val cleanId = creatorId.trim()
        val cleanName = creatorName.trim()
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        val cacheKey = "$cleanService|$cleanId|${cleanName.lowercase()}|$page|$limit|$cleanSort"

        creatorMediaCache.get(cacheKey)?.let { return it }

        return coalesceInFlight(inFlightCreatorMedia, cacheKey) {
            creatorMediaCache.get(cacheKey)?.let { return@coalesceInFlight it }

            val directUrl = if (cleanId.isNotEmpty()) {
                buildCreatorPostsUrl(
                    service = cleanService,
                    creatorId = cleanId,
                    page = page,
                    limit = limit,
                    sort = cleanSort
                )
            } else null

            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "$WEB_BASE/creators"
            )

            var directError: Exception? = null
            var jsonStr = ""

            if (directUrl != null) {
                Log.d(TAG, "Fetching creator posts by ID: $directUrl")
                jsonStr = try {
                    NetworkClient.getHtml(directUrl, headers)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    directError = e
                    Log.w(TAG, "Direct creator posts call failed: ${e.message}")
                    ""
                }
            }

            if (jsonStr.isBlank() && directError != null && cleanName.isNotEmpty()) {
                val searchUrl = "$POSTS_API?q=${URLEncoder.encode(cleanName, "UTF-8")}&o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
                Log.d(TAG, "Fetching creator posts fallback: $searchUrl")
                jsonStr = try {
                    NetworkClient.getHtml(searchUrl, headers)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    throw directError
                }
            } else if (jsonStr.isBlank() && directError != null) {
                throw directError
            } else if (directUrl == null && cleanName.isNotEmpty()) {
                val searchUrl = "$POSTS_API?q=${URLEncoder.encode(cleanName, "UTF-8")}&o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
                Log.d(TAG, "Fetching creator posts by name: $searchUrl")
                jsonStr = NetworkClient.getHtml(searchUrl, headers)
            }

            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val postsArray = jsonObject.optJSONArray("posts") ?: return@coalesceInFlight emptyList()
            val items = ArrayList<OnlyhavenMediaItem>(postsArray.length())

            for (i in 0 until postsArray.length()) {
                val post = postsArray.optJSONObject(i) ?: continue
                parsePostObject(post)?.let { items.add(it) }
            }
            if (items.isNotEmpty()) {
                creatorMediaCache.put(cacheKey, items)
            }
            items
        }
    }

    internal fun parseTimestampMillis(post: JSONObject): Long {
        val candidateKeys = listOf("published", "publishedAt", "added", "createdAt", "imported")
        for (key in candidateKeys) {
            if (!post.has(key) || post.isNull(key)) continue
            val raw = post.opt(key)
            when (raw) {
                is Number -> {
                    val value = raw.toLong()
                    if (value > 0L) {
                        // Unix epoch seconds (< 10^11) -> convert to millis
                        return if (value < 100_000_000_000L) value * 1000L else value
                    }
                }
                is String -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) continue
                    trimmed.toLongOrNull()?.let { numeric ->
                        if (numeric > 0L) {
                            return if (numeric < 100_000_000_000L) numeric * 1000L else numeric
                        }
                    }
                    parseIsoDateMillis(trimmed)?.let { if (it > 0L) return it }
                }
            }
        }
        return 0L
    }

    private fun parseIsoDateMillis(value: String): Long? {
        val formatters = isoDateFormatters.get() ?: return null
        for (sdf in formatters) {
            try {
                val parsed = sdf.parse(value)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    internal fun normalizeMediaKind(
        rawKind: String?,
        mimeType: String? = null,
        filename: String? = null,
        url: String? = null,
        defaultKind: String = "post"
    ): String {
        val k = rawKind?.trim()?.lowercase(Locale.US).orEmpty()
        when (k) {
            "image", "photo", "picture", "img" -> return "image"
            "gif" -> return "gif"
            "video", "movie", "clip", "vid" -> return "video"
        }
        val mime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (mime.contains("gif")) return "gif"
        if (mime.startsWith("image/")) return "image"
        if (mime.startsWith("video/")) return "video"

        val candidates = listOfNotNull(filename, url)
        for (raw in candidates) {
            val path = raw.trim().substringBefore('?').substringBefore('#').lowercase(Locale.US)
            if (path.endsWith(".gif")) return "gif"
            if (path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") ||
                path.endsWith(".webp") || path.endsWith(".avif") || path.endsWith(".bmp") ||
                path.endsWith(".heic") || path.endsWith(".heif")
            ) {
                return "image"
            }
            if (path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mov") ||
                path.endsWith(".webm") || path.endsWith(".mkv") || path.endsWith(".avi") ||
                path.endsWith(".3gp")
            ) {
                return "video"
            }
        }
        return if (k == "post") "post" else defaultKind
    }

    internal fun isPlaceholderCreatorName(value: String?, id: String): Boolean {
        val cleanVal = value?.trim().orEmpty()
        if (cleanVal.isEmpty()) return true
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return false
        if (cleanVal.equals(cleanId, ignoreCase = true)) return true
        if (cleanId.all { it.isDigit() } && cleanVal.removePrefix("@").equals(cleanId, ignoreCase = true)) return true
        return false
    }

    internal fun isPlaceholderPostCreatorName(value: String?, creatorId: String): Boolean {
        return isPlaceholderCreatorName(value, creatorId) ||
            value?.trim().equals("Creator", ignoreCase = true)
    }

    private fun extractCleanCaption(post: JSONObject): String {
        val plainDirect = post.optCleanString("captionText")
            .ifBlank { post.optCleanString("contentText") }
            .trim()
        if (plainDirect.isNotEmpty()) return plainDirect

        val rawTitle = post.optCleanString("title").trim()
        val rawCaption = post.optCleanString("caption")
            .ifBlank { post.optCleanString("content") }
            .ifBlank { post.optCleanString("text") }
            .trim()
        val cleanCaption = if (rawCaption.contains('<') && rawCaption.contains('>')) {
            runCatching { Jsoup.parse(rawCaption).text().trim() }.getOrDefault(rawCaption)
        } else {
            rawCaption
        }
        val cleanTitle = if (rawTitle.contains('<') && rawTitle.contains('>')) {
            runCatching { Jsoup.parse(rawTitle).text().trim() }.getOrDefault(rawTitle)
        } else {
            rawTitle
        }
        return when {
            cleanCaption.isNotEmpty() && cleanCaption.length >= cleanTitle.length -> cleanCaption
            cleanTitle.isNotEmpty() -> cleanTitle
            cleanCaption.isNotEmpty() -> cleanCaption
            else -> ""
        }
    }

    private fun extractAttachmentsArray(post: JSONObject): JSONArray? {
        post.optJSONArray("attachments")?.let { return it }
        post.optJSONArray("media")?.let { return it }
        post.optJSONArray("files")?.let { return it }
        val single = post.optJSONObject("file") ?: post.optJSONObject("attachment")
        if (single != null && single.length() > 0) {
            return JSONArray().put(single)
        }
        return null
    }

    internal fun parsePostObject(post: JSONObject): OnlyhavenMediaItem? {
        val postId = post.optCleanString("id").ifBlank { post.optCleanString("postId") }
        val caption = extractCleanCaption(post)
        val publishedAtMillis = parseTimestampMillis(post)
        val attachments = extractAttachmentsArray(post) ?: return null
        val postMediaList = mutableListOf<OnlyhavenMediaItem>()

        for (j in 0 until attachments.length()) {
            val att = attachments.optJSONObject(j) ?: continue
            val isLocked = att.optBoolean("locked", false)
            if (isLocked) continue

            val sha256 = att.optCleanString("sha256")
            val directOrigUrl = att.optCleanString("originalUrl")
                .ifBlank { att.optCleanString("url") }
            val directThumbUrl = att.optCleanString("thumbnailUrl")
                .ifBlank { att.optCleanString("previewUrl") }
            if (sha256.isEmpty() && directOrigUrl.isEmpty() && directThumbUrl.isEmpty()) continue

            val attId = att.optCleanString("id").ifEmpty { "${postId}_$j" }
            val originalFilename = att.optCleanString("originalFilename")
                .ifBlank { att.optCleanString("name") }
            val rawMime = att.optCleanString("mimeType")
                .ifBlank { att.optCleanString("mime_type") }
            val kind = normalizeMediaKind(
                rawKind = att.optCleanString("kind").ifBlank { att.optCleanString("type") },
                mimeType = rawMime,
                filename = originalFilename,
                url = directOrigUrl.ifBlank { directThumbUrl },
                defaultKind = "image"
            )
            val mimeType = rawMime.ifEmpty {
                when (kind) {
                    "video" -> "video/mp4"
                    "gif" -> "image/gif"
                    else -> "image/jpeg"
                }
            }
            val width = att.optInt("width", 0)
            val height = att.optInt("height", 0)
            val durationMs = if (att.has("durationMs") && !att.isNull("durationMs")) att.optLong("durationMs") else null

            val thumbUrl = if (directThumbUrl.isNotBlank()) {
                directThumbUrl
            } else if (sha256.isNotEmpty()) {
                "$IMG_BASE/thumbnail/$sha256/preview.webp"
            } else {
                directOrigUrl
            }
            val ext = when {
                mimeType.contains("png", ignoreCase = true) || originalFilename.endsWith(".png", ignoreCase = true) -> "png"
                mimeType.contains("webp", ignoreCase = true) || originalFilename.endsWith(".webp", ignoreCase = true) -> "webp"
                kind == "gif" || mimeType.contains("gif", ignoreCase = true) || originalFilename.endsWith(".gif", ignoreCase = true) -> "gif"
                else -> "jpg"
            }
            val variantName = if (att.has("variants") && !att.isNull("variants")) {
                val varArr = att.optJSONArray("variants")
                if (varArr != null && varArr.length() > 0) {
                    varArr.optJSONObject(0).optCleanString("name")
                } else ""
            } else ""

            val origUrl = when {
                directOrigUrl.isNotBlank() -> directOrigUrl
                variantName.isNotBlank() && sha256.isNotEmpty() -> "$MEDIA_BASE/$sha256/$variantName"
                kind == "video" && sha256.isNotEmpty() -> "$MEDIA_BASE/$sha256/original.mp4"
                sha256.isNotEmpty() -> "$MEDIA_BASE/$sha256/original.$ext"
                else -> thumbUrl
            }

            postMediaList.add(
                OnlyhavenMediaItem(
                    id = attId,
                    sha256 = sha256,
                    kind = kind,
                    mimeType = mimeType,
                    originalFilename = originalFilename,
                    width = width,
                    height = height,
                    durationMs = durationMs,
                    thumbnailUrl = thumbUrl,
                    originalUrl = origUrl,
                    postCaption = caption,
                    postId = postId,
                    publishedAt = publishedAtMillis
                )
            )
        }

        if (postMediaList.isEmpty()) return null
        val cover = postMediaList.first()
        return cover.copy(postAttachments = postMediaList)
    }

    // =========================================================================
    // ONLYHAVEN (CUM.ST) PUBLIC HYDRATION & BOOKMARK MERGE HELPERS
    // =========================================================================

    fun effectiveUserAgent(): String = NetworkClient.DEFAULT_BROWSER_UA

    private data class WebViewFetchResult(
        val status: Int,
        val body: String,
        val fromWebView: Boolean = false
    )

    private suspend fun executePublicGet(
        url: String,
        referer: String = "$WEB_BASE_URL/creators",
        maxAttempts: Int = 2
    ): WebViewFetchResult {
        var lastResult = WebViewFetchResult(-1, "")
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            var retryAfterMs: Long? = null
            val current = try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Referer", referer)
                    .header("User-Agent", effectiveUserAgent())
                    .get()
                    .build()
                NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                    val retryHeader = resp.header("Retry-After")?.trim()?.toLongOrNull()
                    if (retryHeader != null && retryHeader > 0L) {
                        retryAfterMs = (retryHeader * 1000L).coerceAtMost(2_500L)
                    }
                    WebViewFetchResult(resp.code, resp.body?.string().orEmpty(), fromWebView = false)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                WebViewFetchResult(-1, "")
            }
            lastResult = current
            if (current.status in 200..299 || current.status == 404 || current.status == 400 || current.status == 401 || current.status == 403) {
                return current
            }
            val shouldRetry = attempt < maxAttempts && (current.status == 429 || current.status in 500..599 || current.status < 0)
            if (shouldRetry) {
                delay(retryAfterMs ?: (450L * attempt))
            }
        }
        return lastResult
    }


    internal fun creatorMapKey(service: String, id: String): String =
        "${service.trim().ifBlank { "onlyfans" }.lowercase(Locale.US)}_${id.trim().lowercase(Locale.US)}"

    private fun pickBetterMediaUrl(existing: String, incoming: String): String {
        val e = existing.trim()
        val i = incoming.trim()
        if (e.isEmpty()) return i
        if (i.isEmpty()) return e
        val eIsLegacyIcon = e.contains("/icons/", ignoreCase = true)
        val iIsLegacyIcon = i.contains("/icons/", ignoreCase = true)
        if (eIsLegacyIcon && !iIsLegacyIcon) return i
        if (!eIsLegacyIcon && iIsLegacyIcon) return e
        val eVersioned = e.contains("?v=")
        val iVersioned = i.contains("?v=")
        if (!eVersioned && iVersioned) return i
        return e
    }

    internal fun mergeCreator(existing: OnlyhavenCreator, incoming: OnlyhavenCreator): OnlyhavenCreator {
        val id = existing.id.ifBlank { incoming.id }
        val existingNameReal = !isPlaceholderCreatorName(existing.name, id)
        val incomingNameReal = !isPlaceholderCreatorName(incoming.name, id)
        val bestName = when {
            incomingNameReal && !existingNameReal -> incoming.name
            existingNameReal -> existing.name
            incomingNameReal -> incoming.name
            else -> incoming.name.ifBlank { existing.name }.ifBlank { id }
        }
        val existingDisplayReal = !isPlaceholderCreatorName(existing.displayName, id)
        val incomingDisplayReal = !isPlaceholderCreatorName(incoming.displayName, id)
        val bestDisplay = when {
            incomingDisplayReal && !existingDisplayReal -> incoming.displayName
            existingDisplayReal -> existing.displayName
            incomingDisplayReal -> incoming.displayName
            !isPlaceholderCreatorName(bestName, id) -> bestName
            else -> incoming.displayName.ifBlank { existing.displayName }.ifBlank { bestName }
        }
        return existing.copy(
            id = id,
            name = bestName,
            displayName = bestDisplay,
            service = existing.service.ifBlank { incoming.service }.ifBlank { "onlyfans" },
            profileUrl = existing.profileUrl.ifBlank { incoming.profileUrl },
            avatarUrl = pickBetterMediaUrl(existing.avatarUrl, incoming.avatarUrl),
            headerUrl = pickBetterMediaUrl(existing.headerUrl, incoming.headerUrl),
            postCount = maxOf(existing.postCount, incoming.postCount),
            videoCount = maxOf(existing.videoCount, incoming.videoCount),
            imageCount = maxOf(existing.imageCount, incoming.imageCount),
            favoritedCount = maxOf(existing.favoritedCount, incoming.favoritedCount),
            savedAt = if (existing.savedAt > 0L) existing.savedAt else incoming.savedAt,
            gender = existing.gender.ifBlank { incoming.gender }
        )
    }

    internal fun isStubSavedPost(post: OnlyhavenSavedPost): Boolean {
        val m = post.mediaItem
        val normalizedKind = normalizeMediaKind(
            rawKind = m.kind,
            mimeType = m.mimeType,
            filename = m.originalFilename,
            url = m.originalUrl,
            defaultKind = "post"
        )
        val hasDirectMediaUrl = m.thumbnailUrl.isNotBlank() ||
            m.originalUrl.contains("cdn.cum.st", ignoreCase = true) ||
            m.originalUrl.contains("img.cum.st", ignoreCase = true)
        return m.sha256.isBlank() &&
            m.postAttachments.isEmpty() &&
            !hasDirectMediaUrl &&
            normalizedKind == "post"
    }

    internal fun mediaRichnessScore(item: OnlyhavenMediaItem): Int {
        val kind = normalizeMediaKind(
            rawKind = item.kind,
            mimeType = item.mimeType,
            filename = item.originalFilename,
            url = item.originalUrl,
            defaultKind = "post"
        )
        val hasRealKind = kind == "image" || kind == "gif" || kind == "video"
        return item.postAttachments.size * 10 +
            (if (item.sha256.isNotBlank()) 20 else 0) +
            (if (hasRealKind) 15 else 0) +
            (if (item.thumbnailUrl.isNotBlank()) 8 else 0) +
            (if (item.originalUrl.contains("cdn.cum.st", ignoreCase = true)) 5 else 0) +
            (if (!item.postCaption.isNullOrBlank()) 2 else 0)
    }

    internal fun mergeSavedPost(existing: OnlyhavenSavedPost, incoming: OnlyhavenSavedPost): OnlyhavenSavedPost {
        val incomingScore = mediaRichnessScore(incoming.mediaItem)
        val existingScore = mediaRichnessScore(existing.mediaItem)
        val preferIncomingMedia = incomingScore > existingScore ||
            (incomingScore == existingScore &&
                !existing.mediaItem.originalUrl.contains("/dm/", ignoreCase = true) &&
                incoming.mediaItem.originalUrl.contains("/dm/", ignoreCase = true))
        val primaryMedia = if (preferIncomingMedia) incoming.mediaItem else existing.mediaItem
        val secondaryMedia = if (preferIncomingMedia) existing.mediaItem else incoming.mediaItem
        val bestMedia = primaryMedia.copy(
            id = primaryMedia.id.ifBlank { secondaryMedia.id },
            postId = primaryMedia.postId.ifBlank { secondaryMedia.postId },
            postCaption = primaryMedia.postCaption?.takeIf { it.isNotBlank() }
                ?: secondaryMedia.postCaption?.takeIf { it.isNotBlank() },
            publishedAt = if (primaryMedia.publishedAt > 0L) primaryMedia.publishedAt else secondaryMedia.publishedAt,
            originalUrl = primaryMedia.originalUrl.ifBlank { secondaryMedia.originalUrl },
            thumbnailUrl = primaryMedia.thumbnailUrl.ifBlank { secondaryMedia.thumbnailUrl }
        )

        val bestCreatorId = existing.creatorId.ifBlank { incoming.creatorId }
        val existingNameReal = !isPlaceholderPostCreatorName(existing.creatorName, bestCreatorId)
        val incomingNameReal = !isPlaceholderPostCreatorName(incoming.creatorName, bestCreatorId)
        val bestCreatorName = when {
            incomingNameReal && !existingNameReal -> incoming.creatorName
            existingNameReal -> existing.creatorName
            incomingNameReal -> incoming.creatorName
            else -> incoming.creatorName.ifBlank { existing.creatorName }.ifBlank { bestCreatorId.ifBlank { "Creator" } }
        }
        val existingDisplayReal = !isPlaceholderPostCreatorName(existing.creatorDisplayName, bestCreatorId)
        val incomingDisplayReal = !isPlaceholderPostCreatorName(incoming.creatorDisplayName, bestCreatorId)
        val bestCreatorDisplayName = when {
            incomingDisplayReal && !existingDisplayReal -> incoming.creatorDisplayName
            existingDisplayReal -> existing.creatorDisplayName
            incomingDisplayReal -> incoming.creatorDisplayName
            !isPlaceholderPostCreatorName(bestCreatorName, bestCreatorId) -> bestCreatorName
            else -> incoming.creatorDisplayName.ifBlank { existing.creatorDisplayName }.ifBlank { bestCreatorName }
        }
        return existing.copy(
            mediaItem = bestMedia,
            creatorId = bestCreatorId,
            creatorName = bestCreatorName,
            creatorDisplayName = bestCreatorDisplayName,
            creatorService = existing.creatorService.ifBlank { incoming.creatorService }.ifBlank { "onlyfans" },
            creatorAvatarUrl = pickBetterMediaUrl(existing.creatorAvatarUrl, incoming.creatorAvatarUrl),
            savedAt = if (existing.savedAt > 0L) existing.savedAt else incoming.savedAt
        )
    }


    internal suspend fun hydrateMissingCreators(
        creators: List<OnlyhavenCreator>,
        includeMetadataRefresh: Boolean = false,
        metadataRefreshCap: Int = 40
    ): Map<String, OnlyhavenCreator> = withContext(Dispatchers.IO) {
        val missingNames = creators.filter { c ->
            c.id.isNotBlank() &&
                (isPlaceholderCreatorName(c.name, c.id) || isPlaceholderCreatorName(c.displayName, c.id))
        }
        val missingNameKeys = missingNames.map { creatorMapKey(it.service, it.id) }.toHashSet()
        val metadataOnly = if (includeMetadataRefresh && metadataRefreshCap > 0) {
            creators.asSequence()
                .filter { c -> c.id.isNotBlank() && c.postCount == 0 && creatorMapKey(c.service, c.id) !in missingNameKeys }
                .take(metadataRefreshCap)
                .toList()
        } else {
            emptyList()
        }
        val targets = missingNames + metadataOnly
        if (targets.isEmpty()) return@withContext emptyMap()

        val results = ConcurrentHashMap<String, OnlyhavenCreator>()
        val gate = Semaphore(4)
        coroutineScope {
            targets.map { creator ->
                async {
                    gate.withPermit {
                        hydrateCreatorDetails(creator)?.let { enriched ->
                            results[creatorMapKey(creator.service, creator.id)] = enriched
                        }
                    }
                }
            }.awaitAll()
        }
        results
    }

    internal suspend fun hydrateMissingPosts(
        posts: List<OnlyhavenSavedPost>,
        mediaHydrationCap: Int = 200,
        metadataRefreshCap: Int = 40
    ): Map<String, OnlyhavenSavedPost> = withContext(Dispatchers.IO) {
        fun postKey(p: OnlyhavenSavedPost): String {
            val pid = p.mediaItem.postId.ifBlank { p.mediaItem.id }
            val srv = p.creatorService.ifBlank { "onlyfans" }
            return if (pid.isNotBlank()) "${srv.lowercase(Locale.US)}_${pid.lowercase(Locale.US)}" else p.id.lowercase(Locale.US)
        }

        val mediaTargets = posts.asSequence()
            .filter { p -> p.creatorId.isNotBlank() && isStubSavedPost(p) }
            .take(mediaHydrationCap.coerceAtLeast(0))
            .toList()
        val mediaKeys = mediaTargets.map(::postKey).toHashSet()
        val metadataTargets = if (metadataRefreshCap > 0) {
            posts.asSequence()
                .filter { p ->
                    p.creatorId.isNotBlank() &&
                        postKey(p) !in mediaKeys &&
                        (isPlaceholderPostCreatorName(p.creatorName, p.creatorId) ||
                            isPlaceholderPostCreatorName(p.creatorDisplayName, p.creatorId) ||
                            (p.mediaItem.postAttachments.isEmpty() && p.mediaItem.postCaption.isNullOrBlank()))
                }
                .take(metadataRefreshCap)
                .toList()
        } else {
            emptyList()
        }
        val targets = mediaTargets + metadataTargets
        if (targets.isEmpty()) return@withContext emptyMap()

        val results = ConcurrentHashMap<String, OnlyhavenSavedPost>()
        val gate = Semaphore(4)
        coroutineScope {
            targets.map { post ->
                async {
                    gate.withPermit {
                        hydrateSavedPostDetails(post)?.let { enriched ->
                            results[postKey(post)] = enriched
                        }
                    }
                }
            }.awaitAll()
        }
        results
    }

    private suspend fun hydrateCreatorDetails(creator: OnlyhavenCreator): OnlyhavenCreator? {
        val service = creator.service.ifBlank { "onlyfans" }
        val id = creator.id.trim()
        if (id.isBlank()) return null
        val url = "$WEB_BASE_URL/api/v1/${URLEncoder.encode(service, "UTF-8")}/user/${URLEncoder.encode(id, "UTF-8")}/profile"
        val resp = executePublicGet(url = url, referer = "$WEB_BASE/")
        if (resp.status in 200..299 && resp.body.trimStart().startsWith("{")) {
            val parsed = runCatching {
                val obj = JSONObject(resp.body)
                val c = obj.optJSONObject("creator") ?: obj.optJSONObject("profile") ?: obj
                val name = c.optCleanString("name").ifBlank { c.optCleanString("public_id") }
                val displayName = c.optCleanString("displayName").ifBlank { c.optCleanString("display_name") }
                val updated = c.optLong("updated", 0L)
                val avatarUrl = c.optCleanString("avatarUrl").ifBlank {
                    if (updated > 0L) "$IMG_BASE/creator/$service/$id/avatar.webp?v=$updated"
                    else "$IMG_BASE/creator/$service/$id/avatar.webp"
                }
                val headerUrl = c.optCleanString("headerUrl").ifBlank {
                    if (updated > 0L) "$IMG_BASE/creator/$service/$id/header.webp?v=$updated"
                    else "$IMG_BASE/creator/$service/$id/header.webp"
                }
                val incoming = OnlyhavenCreator(
                    id = id,
                    name = name,
                    displayName = displayName,
                    service = c.optCleanString("service").ifBlank { service },
                    profileUrl = "$WEB_BASE_URL/creators/$service/$id?display=collages",
                    avatarUrl = avatarUrl,
                    headerUrl = headerUrl,
                    postCount = c.optInt("postCount", c.optInt("post_count", 0)),
                    videoCount = c.optInt("videoCount", c.optInt("video_count", 0)),
                    imageCount = c.optInt("imageCount", c.optInt("image_count", 0)),
                    favoritedCount = c.optInt("bookmarked", c.optInt("favorited", c.optInt("favoritedCount", 0))),
                    savedAt = creator.savedAt,
                    gender = c.optCleanString("gender")
                )
                mergeCreator(creator, incoming)
            }.getOrNull()
            if (parsed != null && parsed.name.isNotBlank()) return parsed
        }
        return null
    }

    private suspend fun hydrateSavedPostDetails(post: OnlyhavenSavedPost): OnlyhavenSavedPost? {
        val service = post.creatorService.ifBlank { "onlyfans" }
        val creatorId = post.creatorId.trim()
        val postId = post.mediaItem.postId.ifBlank { post.mediaItem.id }.trim()
        if (creatorId.isBlank() || postId.isBlank()) return null

        val preferDm = post.mediaItem.originalUrl.contains("/dm/", ignoreCase = true)
        val segments = if (preferDm) listOf("dm", "post") else listOf("post", "dm")
        val encodedService = URLEncoder.encode(service, "UTF-8")
        val encodedCreator = URLEncoder.encode(creatorId, "UTF-8")
        val encodedPost = URLEncoder.encode(postId, "UTF-8")

        for (segment in segments) {
            val isDm = segment == "dm"
            val url = "$WEB_BASE_URL/api/v1/$encodedService/user/$encodedCreator/$segment/$encodedPost"
            val resp = executePublicGet(url = url, referer = "$WEB_BASE/")
            if (resp.status in 200..299 && resp.body.trimStart().startsWith("{")) {
                val obj = runCatching { JSONObject(resp.body) }.getOrNull() ?: return null
                val postObj = obj.optJSONObject("post") ?: obj.optJSONObject("dm") ?: obj
                val media = parsePostObject(postObj) ?: parseMinimalPostFallback(postObj, service, creatorId, isDm = isDm)
                val creatorObj = postObj.optJSONObject("creator") ?: obj.optJSONObject("creator")
                val creatorName = creatorObj.optCleanString("name")
                    .ifBlank { postObj.optCleanString("creatorName") }
                    .ifBlank { postObj.optCleanString("username") }
                val creatorDisplayName = creatorObj.optCleanString("displayName")
                    .ifBlank { postObj.optCleanString("creatorDisplayName") }
                val avatar = creatorObj.optCleanString("avatarUrl").ifBlank {
                    "$IMG_BASE/creator/$service/$creatorId/avatar.webp"
                }
                val incoming = post.copy(
                    mediaItem = media.copy(postId = media.postId.ifBlank { postId }),
                    creatorId = creatorId,
                    creatorName = creatorName,
                    creatorDisplayName = creatorDisplayName,
                    creatorService = service,
                    creatorAvatarUrl = avatar
                )
                return mergeSavedPost(post, incoming)
            }
            if (resp.status != 404) {
                break
            }
        }
        return null
    }


    private fun parseMinimalPostFallback(
        post: JSONObject,
        service: String,
        creatorId: String,
        isDm: Boolean = false
    ): OnlyhavenMediaItem {
        val postId = post.optCleanString("id").ifBlank { post.optCleanString("postId") }
        val caption = extractCleanCaption(post)
        val publishedAtMillis = parseTimestampMillis(post)
        val rawUrl = post.optCleanString("originalUrl")
            .ifBlank { post.optCleanString("url") }
            .ifBlank { post.optCleanString("thumbnailUrl") }
        val rawThumb = post.optCleanString("thumbnailUrl")
            .ifBlank { post.optCleanString("previewUrl") }
            .ifBlank { rawUrl }
        val sha256 = post.optCleanString("sha256")
        val rawMime = post.optCleanString("mimeType").ifBlank { post.optCleanString("mime_type") }
        val filename = post.optCleanString("originalFilename").ifBlank { post.optCleanString("name") }
        val cleanKind = normalizeMediaKind(
            rawKind = post.optCleanString("kind"),
            mimeType = rawMime,
            filename = filename,
            url = rawUrl.ifBlank { rawThumb },
            defaultKind = if (rawUrl.isNotBlank() || sha256.isNotBlank()) "image" else "post"
        )
        val segment = if (isDm) "dm" else "post"
        val fallbackPageUrl = if (creatorId.isNotBlank() && postId.isNotBlank()) {
            "$WEB_BASE_URL/creators/$service/$creatorId/$segment/$postId"
        } else {
            ""
        }
        return OnlyhavenMediaItem(
            id = postId.ifBlank { "${creatorId}_post" },
            sha256 = sha256,
            kind = cleanKind,
            mimeType = rawMime.ifBlank {
                when (cleanKind) {
                    "video" -> "video/mp4"
                    "gif" -> "image/gif"
                    "image" -> "image/jpeg"
                    else -> "text/plain"
                }
            },
            originalFilename = filename,
            width = post.optInt("width", 0),
            height = post.optInt("height", 0),
            durationMs = if (post.has("durationMs") && !post.isNull("durationMs")) post.optLong("durationMs") else null,
            thumbnailUrl = rawThumb.ifBlank { if (sha256.isNotBlank()) "$IMG_BASE/thumbnail/$sha256/preview.webp" else "" },
            originalUrl = rawUrl.ifBlank { fallbackPageUrl },
            postCaption = caption,
            postId = postId,
            publishedAt = publishedAtMillis,
            postAttachments = emptyList()
        )
    }
}
