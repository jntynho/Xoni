package com.example.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.util.BoundedTtlCache
import com.example.util.CentralCacheRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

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

data class OnlyhavenAccountSession(
    val userId: String = "",
    val username: String = "",
    val email: String = "",
    val sessionToken: String = "",
    val loggedInAtMs: Long = 0L
) {
    val isLoggedIn: Boolean
        get() = sessionToken.isNotBlank() || userId.isNotBlank() || username.isNotBlank()

    fun toCompactJson(): String {
        if (!isLoggedIn) return ""
        return JSONObject().apply {
            if (userId.isNotBlank()) put("uid", userId)
            if (username.isNotBlank()) put("un", username)
            if (email.isNotBlank()) put("em", email)
            if (sessionToken.isNotBlank()) put("st", sessionToken)
            if (loggedInAtMs > 0L) put("at", loggedInAtMs)
        }.toString()
    }

    companion object {
        fun fromJson(raw: String?): OnlyhavenAccountSession? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val session = OnlyhavenAccountSession(
                    userId = obj.optString("uid", obj.optString("userId", "")).trim(),
                    username = obj.optString("un", obj.optString("username", "")).trim(),
                    email = obj.optString("em", obj.optString("email", "")).trim(),
                    sessionToken = obj.optString("st", obj.optString("sessionToken", "")).trim(),
                    loggedInAtMs = obj.optLong("at", obj.optLong("loggedInAtMs", 0L))
                )
                if (session.isLoggedIn) session else null
            }.getOrNull()
        }
    }
}

data class OnlyhavenAccountUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

data class OnlyhavenBookmarksSnapshot(
    val creators: List<OnlyhavenCreator>,
    val posts: List<OnlyhavenSavedPost>,
    val creatorKeys: Set<String>,
    val postKeys: Set<String>
)

class OnlyhavenAuthRequiredException(
    message: String = "Sign in on cum.st via Browser to sync OnlyHaven bookmarks."
) : Exception(message)

object OnlyhavenScraper {
    private const val TAG = "OnlyhavenScraper"
    private const val API_BASE = "https://cum.st/api/v1/creators"
    private const val POSTS_API = "https://cum.st/api/v1/posts"
    const val WEB_BASE_URL = "https://cum.st"
    const val LOGIN_PAGE_URL = "https://cum.st/auth/signin"
    const val BOOKMARKS_PAGE_URL = "https://cum.st/account/bookmarks"
    private const val WEB_BASE = WEB_BASE_URL
    private const val IMG_BASE = "https://img.cum.st"
    private const val MEDIA_BASE = "https://cdn.cum.st/media"
    const val DEFAULT_GENDER = "woman"

    private const val ACCOUNT_PREFS_NAME = "onlyhaven_account_prefs_v1"
    private const val KEY_ACCOUNT_SESSION_JSON = "onlyhaven_account_session_json"
    private const val KEY_USER_AGENT = "onlyhaven_user_agent"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var webViewUserAgent: String? = null

    @Volatile
    private var cachedWebViewBookmarksJson: String? = null

    @Volatile
    private var cachedWebViewBookmarksAtMs: Long = 0L

    private val webViewFetchMutex = Semaphore(1)

    private val initialized = AtomicBoolean(false)
    private val _accountSession = MutableStateFlow(OnlyhavenAccountSession())
    val accountSession: StateFlow<OnlyhavenAccountSession> = _accountSession.asStateFlow()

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
    // ONLYHAVEN (CUM.ST) BROWSER-ONLY SESSION & BOOKMARK SYNC API
    // =========================================================================

    fun effectiveUserAgent(): String =
        webViewUserAgent?.takeIf { it.isNotBlank() } ?: NetworkClient.DEFAULT_BROWSER_UA

    fun sanitizeWebViewUserAgent(rawUa: String?): String? {
        val raw = rawUa?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return raw.replace(Regex(";\\s*wv\\)"), ")")
    }

    fun getCurrentSession(): OnlyhavenAccountSession = _accountSession.value

    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (initialized.compareAndSet(false, true)) {
            restoreSessionFromPrefs(context.applicationContext)
        }
    }

    private fun restoreSessionFromPrefs(context: Context) {
        runCatching {
            val prefs = context.getSharedPreferences(ACCOUNT_PREFS_NAME, Context.MODE_PRIVATE)
            val savedUa = prefs.getString(KEY_USER_AGENT, null)?.trim()
            if (!savedUa.isNullOrBlank()) {
                webViewUserAgent = savedUa
            }
            val parsed = OnlyhavenAccountSession.fromJson(prefs.getString(KEY_ACCOUNT_SESSION_JSON, null))
            if (parsed != null) {
                seedSessionIntoClients(parsed)
                _accountSession.value = parsed
            }
        }
    }

    private fun persistAccountSession(session: OnlyhavenAccountSession, context: Context? = appContext) {
        val ctx = context?.applicationContext ?: return
        runCatching {
            val prefs = ctx.getSharedPreferences(ACCOUNT_PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().apply {
                if (session.isLoggedIn) {
                    putString(KEY_ACCOUNT_SESSION_JSON, session.toCompactJson())
                } else {
                    remove(KEY_ACCOUNT_SESSION_JSON)
                }
                val ua = webViewUserAgent
                if (!ua.isNullOrBlank()) putString(KEY_USER_AGENT, ua)
            }.apply()
        }
    }

    fun exportAccountSessionJson(context: Context? = appContext): String {
        if (context != null && !initialized.get()) {
            initialize(context)
        }
        return _accountSession.value.toCompactJson()
    }

    fun restoreAccountSession(session: OnlyhavenAccountSession, context: Context) {
        appContext = context.applicationContext
        initialized.set(true)
        if (!session.isLoggedIn) return
        seedSessionIntoClients(session)
        _accountSession.value = session
        persistAccountSession(session, context)
    }

    private fun seedSessionIntoClients(session: OnlyhavenAccountSession) {
        if (session.sessionToken.isNotBlank()) {
            NetworkClient.seedCookie(WEB_BASE_URL, "__Secure-better-auth.session_token", session.sessionToken, "cum.st")
            NetworkClient.seedCookie(WEB_BASE_URL, "better-auth.session_token", session.sessionToken, "cum.st")
            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                val existing = cm.getCookie(WEB_BASE_URL).orEmpty()
                if (!existing.contains("__Secure-better-auth.session_token", ignoreCase = true)) {
                    cm.setCookie(WEB_BASE_URL, "__Secure-better-auth.session_token=${session.sessionToken}; Path=/; Domain=.cum.st; Secure")
                }
                if (!existing.contains("better-auth.session_token", ignoreCase = true)) {
                    cm.setCookie(WEB_BASE_URL, "better-auth.session_token=${session.sessionToken}; Path=/; Domain=.cum.st")
                }
                cm.flush()
            }
        }
    }

    private fun parseCookieHeaderMap(rawCookieHeader: String?): Map<String, String> {
        if (rawCookieHeader.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        rawCookieHeader.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    map[name] = value
                }
            }
        }
        return map
    }

    fun syncCookieManagerToOkHttp(urlStr: String = WEB_BASE_URL): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        runCatching {
            val cm = CookieManager.getInstance()
            runCatching { cm.flush() }
            val candidateUrls = listOf(
                urlStr,
                WEB_BASE_URL,
                "$WEB_BASE_URL/",
                "https://www.cum.st/",
                BOOKMARKS_PAGE_URL,
                "$WEB_BASE_URL/api/auth/get-session",
                "$WEB_BASE_URL/api/v1/bookmarks"
            ).distinct()
            candidateUrls.forEach { target ->
                val raw = cm.getCookie(target) ?: return@forEach
                NetworkClient.seedCookieHeader(WEB_BASE_URL, raw, "cum.st")
                val parsed = parseCookieHeaderMap(raw)
                parsed.forEach { (k, v) ->
                    merged[k] = v
                }
            }
        }
        return merged
    }

    private fun extractSessionTokenFromCookies(cookies: Map<String, String>): String {
        return cookies["__Secure-better-auth.session_token"]
            ?: cookies["__Host-better-auth.session_token"]
            ?: cookies["better-auth.session_token"]
            ?: cookies["__Secure-better-auth.session_data"]
            ?: cookies["better-auth.session_data"]
            ?: cookies.entries.firstOrNull { (k, _) ->
                (k.contains("better-auth", ignoreCase = true) && k.contains("session", ignoreCase = true)) ||
                    k.endsWith("session_token", ignoreCase = true) ||
                    k.endsWith("session-token", ignoreCase = true)
            }?.value
            ?: ""
    }

    internal fun parseBetterAuthSessionJson(
        rawJson: String?,
        fallbackSessionToken: String = ""
    ): OnlyhavenAccountSession? {
        if (rawJson.isNullOrBlank() || rawJson.trim().equals("null", ignoreCase = true)) {
            return null
        }
        return runCatching {
            val obj = JSONObject(rawJson)
            val dataObj = obj.optJSONObject("data") ?: obj
            val userObj = dataObj.optJSONObject("user") ?: obj.optJSONObject("user") ?: return@runCatching null
            val sessionObj = dataObj.optJSONObject("session") ?: obj.optJSONObject("session")
            val userId = userObj.optCleanString("id")
            val username = userObj.optCleanString("username")
                .ifBlank { userObj.optCleanString("name") }
                .ifBlank { userObj.optCleanString("email").substringBefore('@') }
            val email = userObj.optCleanString("email")
            val token = sessionObj?.optCleanString("token").orEmpty()
                .ifBlank { fallbackSessionToken }
            if (userId.isBlank() && username.isBlank() && token.isBlank()) {
                return@runCatching null
            }
            OnlyhavenAccountSession(
                userId = userId,
                username = username.ifBlank { "Member" },
                email = email,
                sessionToken = token,
                loggedInAtMs = System.currentTimeMillis()
            )
        }.getOrNull()
    }

    fun cachePrefetchedBookmarksJson(rawJson: String?) {
        val clean = rawJson?.trim().orEmpty()
        if (clean.startsWith("{") || clean.startsWith("[")) {
            cachedWebViewBookmarksJson = clean
            cachedWebViewBookmarksAtMs = System.currentTimeMillis()
        }
    }

    fun saveWebViewSession(
        url: String? = null,
        userAgent: String? = null,
        sessionProbeJson: String? = null,
        prefetchedBookmarksJson: String? = null
    ): Boolean {
        sanitizeWebViewUserAgent(userAgent)?.let { clean ->
            webViewUserAgent = clean
            appContext?.let { ctx ->
                runCatching {
                    ctx.getSharedPreferences(ACCOUNT_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_USER_AGENT, clean)
                        .apply()
                }
            }
        }
        cachePrefetchedBookmarksJson(prefetchedBookmarksJson)
        val cookies = syncCookieManagerToOkHttp(url ?: WEB_BASE_URL)
        val okCookies = NetworkClient.getCookiesSnapshot(WEB_BASE_URL)
        val mergedCookies = LinkedHashMap<String, String>(cookies.size + okCookies.size).apply {
            putAll(okCookies)
            putAll(cookies)
        }
        val cookieToken = extractSessionTokenFromCookies(mergedCookies)
        val parsedProbe = parseBetterAuthSessionJson(sessionProbeJson, fallbackSessionToken = cookieToken)
        if (parsedProbe != null && parsedProbe.isLoggedIn) {
            val effectiveToken = cookieToken.ifBlank { parsedProbe.sessionToken }
            val updated = parsedProbe.copy(
                sessionToken = effectiveToken,
                loggedInAtMs = _accountSession.value.loggedInAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            if (cookieToken.isBlank() && effectiveToken.isNotBlank()) {
                seedSessionIntoClients(updated)
            }
            _accountSession.value = updated
            persistAccountSession(updated)
            return true
        }
        if (cookieToken.isNotBlank()) {
            val existing = _accountSession.value
            val updated = existing.copy(
                sessionToken = cookieToken,
                username = existing.username.ifBlank { "OnlyHaven Member" },
                loggedInAtMs = existing.loggedInAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            _accountSession.value = updated
            persistAccountSession(updated)
            return true
        }
        return false
    }

    private data class WebViewFetchResult(
        val status: Int,
        val body: String,
        val fromWebView: Boolean = false
    )

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchViaCumStWebView(
        url: String,
        method: String = "GET",
        jsonBody: String? = null
    ): WebViewFetchResult? {
        val ctx = appContext ?: return null
        return webViewFetchMutex.withPermit {
            withTimeoutOrNull(18_000L) {
                suspendCancellableCoroutine<WebViewFetchResult?> { cont ->
                    val mainHandler = Handler(Looper.getMainLooper())
                    mainHandler.post {
                        var webView: WebView? = null
                        val finished = AtomicBoolean(false)
                        val fetchDispatched = AtomicBoolean(false)

                        fun finish(result: WebViewFetchResult?) {
                            if (finished.compareAndSet(false, true)) {
                                runCatching { CookieManager.getInstance().flush() }
                                mainHandler.post {
                                    runCatching {
                                        webView?.removeJavascriptInterface("OnlyhavenBgBridge")
                                        webView?.stopLoading()
                                        webView?.webViewClient = WebViewClient()
                                        webView?.destroy()
                                    }
                                    webView = null
                                }
                                if (cont.isActive) {
                                    cont.resumeWith(Result.success(result))
                                }
                            }
                        }

                        cont.invokeOnCancellation {
                            finish(null)
                        }

                        try {
                            val wv = WebView(ctx)
                            webView = wv
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(wv, true)
                            cm.flush()

                            wv.settings.javaScriptEnabled = true
                            wv.settings.domStorageEnabled = true
                            wv.settings.databaseEnabled = true
                            sanitizeWebViewUserAgent(wv.settings.userAgentString)?.let { clean ->
                                wv.settings.userAgentString = clean
                            }

                            val bridge = object {
                                @JavascriptInterface
                                fun onResult(status: Int, body: String?) {
                                    finish(WebViewFetchResult(status, body.orEmpty()))
                                }
                            }
                            wv.addJavascriptInterface(bridge, "OnlyhavenBgBridge")

                            val escapedUrl = JSONObject.quote(url)
                            val escapedMethod = JSONObject.quote(method)
                            val escapedBody = if (jsonBody != null) JSONObject.quote(jsonBody) else "null"
                            val jsFetch = """
                                (function() {
                                  try {
                                    var opts = { method: $escapedMethod, credentials: 'include' };
                                    var reqBody = $escapedBody;
                                    if (reqBody !== null) {
                                      opts.headers = { 'Content-Type': 'application/json', 'Accept': 'application/json' };
                                      opts.body = reqBody;
                                    } else {
                                      opts.headers = { 'Accept': 'application/json, text/html' };
                                    }
                                    fetch($escapedUrl, opts)
                                      .then(function(r) {
                                        return r.text().then(function(txt) {
                                          window.OnlyhavenBgBridge.onResult(r.status || 200, txt || '');
                                        });
                                      })
                                      .catch(function() {
                                        window.OnlyhavenBgBridge.onResult(-1, '');
                                      });
                                  } catch (e) {
                                    window.OnlyhavenBgBridge.onResult(-1, '');
                                  }
                                })();
                            """.trimIndent()

                            wv.webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    if (finished.get() || loadedUrl.isNullOrBlank() || loadedUrl == "about:blank") return
                                    if (fetchDispatched.compareAndSet(false, true)) {
                                        view?.evaluateJavascript(jsFetch, null)
                                    }
                                }
                            }
                            wv.loadUrl(BOOKMARKS_PAGE_URL)
                        } catch (t: Throwable) {
                            finish(null)
                        }
                    }
                }
            }
        }
    }

    internal fun isSvelteKitRedirect(body: String): Boolean {
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{")) return false
        val firstLine = trimmed.lineSequence().firstOrNull().orEmpty()
        return firstLine.contains("\"type\"") &&
            (firstLine.contains("\"type\":\"redirect\"") || firstLine.contains("\"type\": \"redirect\""))
    }

    private suspend fun executeAuthenticatedGet(
        url: String,
        referer: String = BOOKMARKS_PAGE_URL,
        accept: String = "application/json",
        allowWebViewFallback: Boolean = true
    ): WebViewFetchResult {
        syncCookieManagerToOkHttp(url)
        var okHttpResult: WebViewFetchResult? = null
        try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", accept)
                .header("Referer", referer)
                .header("Origin", WEB_BASE_URL)
                .header("User-Agent", effectiveUserAgent())
                .get()
                .build()
            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                okHttpResult = WebViewFetchResult(resp.code, resp.body?.string().orEmpty(), fromWebView = false)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            okHttpResult = null
        }

        val primary = okHttpResult
        val expectsJson = accept.contains("application/json", ignoreCase = true)
        val looksLikeCloudflareOrAuthBlock = primary == null ||
            primary.status == 401 ||
            primary.status == 403 ||
            (expectsJson && primary.body.trimStart().startsWith("<")) ||
            (expectsJson && isSvelteKitRedirect(primary.body))

        if (allowWebViewFallback && looksLikeCloudflareOrAuthBlock) {
            val wvResp = fetchViaCumStWebView(url)
            if (wvResp != null && wvResp.status > 0) {
                syncCookieManagerToOkHttp(url)
                return wvResp.copy(fromWebView = true)
            }
        }
        return primary ?: WebViewFetchResult(-1, "")
    }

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

    suspend fun refreshSessionProfile(context: Context): Result<OnlyhavenAccountSession> = withContext(Dispatchers.IO) {
        initialize(context)
        syncCookieManagerToOkHttp(WEB_BASE_URL)
        val okCookies = NetworkClient.getCookiesSnapshot(WEB_BASE_URL)
        val cookieToken = extractSessionTokenFromCookies(okCookies)
        try {
            val resp = executeAuthenticatedGet(
                url = "$WEB_BASE_URL/api/auth/get-session",
                referer = BOOKMARKS_PAGE_URL,
                accept = "application/json",
                allowWebViewFallback = true
            )
            if (resp.status == 401 || resp.status == 403) {
                clearLocalSessionState(context)
                return@withContext Result.failure(OnlyhavenAuthRequiredException("Session expired. Please sign in via Browser."))
            }
            if (resp.status !in 200..299) {
                val current = _accountSession.value
                return@withContext if (current.isLoggedIn && cookieToken.isNotBlank() && resp.status < 0) {
                    Result.success(current)
                } else {
                    Result.failure(IllegalStateException("Failed to verify session (HTTP ${resp.status})"))
                }
            }
            val latestCookies = syncCookieManagerToOkHttp(WEB_BASE_URL) + NetworkClient.getCookiesSnapshot(WEB_BASE_URL)
            val latestToken = extractSessionTokenFromCookies(latestCookies).ifBlank { cookieToken }
            val parsed = parseBetterAuthSessionJson(resp.body, fallbackSessionToken = latestToken)
            if (parsed != null && parsed.isLoggedIn) {
                _accountSession.value = parsed
                persistAccountSession(parsed, context)
                Result.success(parsed)
            } else if (latestToken.isNotBlank() && (resp.body.isBlank() || resp.body.trim().equals("null", ignoreCase = true))) {
                Result.success(_accountSession.value)
            } else {
                clearLocalSessionState(context)
                Result.failure(OnlyhavenAuthRequiredException("Not signed in on cum.st."))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val current = _accountSession.value
            if (current.isLoggedIn && cookieToken.isNotBlank()) {
                Result.success(current)
            } else {
                Result.failure(e)
            }
        }
    }

    private fun clearLocalSessionState(context: Context) {
        _accountSession.value = OnlyhavenAccountSession()
        cachedWebViewBookmarksJson = null
        cachedWebViewBookmarksAtMs = 0L
        runCatching {
            context.getSharedPreferences(ACCOUNT_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_ACCOUNT_SESSION_JSON)
                .apply()
        }
        NetworkClient.clearCookiesForDomains("cum.st")
        runCatching {
            val cm = CookieManager.getInstance()
            listOf(
                "better-auth.session_token",
                "__Secure-better-auth.session_token",
                "__Host-better-auth.session_token",
                "better-auth.session_data",
                "__Secure-better-auth.session_data"
            ).forEach { name ->
                cm.setCookie(WEB_BASE_URL, "$name=; Max-Age=0; Path=/; Domain=.cum.st")
                cm.setCookie(WEB_BASE_URL, "$name=; Max-Age=0; Path=/")
            }
            cm.flush()
        }
    }

    fun logoutAccount(context: Context) {
        appContext = context.applicationContext
        val cookieHeader = NetworkClient.getCookieHeader(WEB_BASE_URL)
        clearLocalSessionState(context.applicationContext)
        if (!cookieHeader.isNullOrBlank()) {
            scraperScope.launch {
                runCatching {
                    val req = Request.Builder()
                        .url("$WEB_BASE_URL/api/auth/sign-out")
                        .header("Accept", "application/json")
                        .header("Origin", WEB_BASE_URL)
                        .header("Referer", BOOKMARKS_PAGE_URL)
                        .header("Cookie", cookieHeader)
                        .header("User-Agent", effectiveUserAgent())
                        .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    NetworkClient.okHttpClient.newCall(req).execute().close()
                }
            }
        }
    }

    suspend fun fetchBookmarkedKeys(onlyKeys: List<String> = emptyList()): Result<Set<String>> =
        withContext(Dispatchers.IO) {
            try {
                val url = buildString {
                    append("$WEB_BASE_URL/api/v1/bookmarks?keys=1")
                    if (onlyKeys.isNotEmpty()) {
                        append("&only=")
                        append(URLEncoder.encode(onlyKeys.joinToString(","), "UTF-8"))
                    }
                }
                val resp = executeAuthenticatedGet(url = url, referer = BOOKMARKS_PAGE_URL)
                if (resp.status == 401 || resp.status == 403) {
                    return@withContext Result.failure(OnlyhavenAuthRequiredException())
                }
                if (resp.status !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.status}"))
                }
                val obj = JSONObject(resp.body)
                val arr = obj.optJSONArray("keys") ?: JSONArray()
                val set = HashSet<String>(arr.length() * 2)
                for (i in 0 until arr.length()) {
                    val raw = arr.optString(i, "").trim()
                    if (raw.isNotEmpty()) {
                        set.add(raw.replace(':', '_'))
                        set.add(raw)
                    }
                }
                Result.success(set)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Result.failure(e)
            }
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

    internal data class ParsedBookmarkKey(
        val kind: String, // "creator" or "post"
        val service: String,
        val creatorId: String,
        val itemId: String,
        val isDm: Boolean = false
    )

    internal fun parseBookmarkKey(rawKey: String): ParsedBookmarkKey? {
        val clean = rawKey.trim()
        if (clean.isEmpty()) return null
        val usesColon = clean.contains(':')
        val parts = if (usesColon) clean.split(':') else clean.split('_')
        if (parts.size < 2) return null
        val joiner = if (usesColon) ":" else "_"
        val first = parts[0].trim().lowercase(Locale.US)
        return when (first) {
            "creator", "user" -> {
                if (parts.size >= 3 && parts[2].isNotBlank()) {
                    val srv = parts[1].trim().ifBlank { "onlyfans" }.lowercase(Locale.US)
                    val cid = parts.drop(2).joinToString(joiner).trim()
                    ParsedBookmarkKey("creator", srv, cid, cid)
                } else null
            }
            "post" -> when {
                parts.size >= 4 -> ParsedBookmarkKey(
                    kind = "post",
                    service = parts[1].trim().ifBlank { "onlyfans" }.lowercase(Locale.US),
                    creatorId = parts[2].trim(),
                    itemId = parts.drop(3).joinToString(joiner).trim()
                )
                parts.size == 3 -> ParsedBookmarkKey(
                    kind = "post",
                    service = parts[1].trim().ifBlank { "onlyfans" }.lowercase(Locale.US),
                    creatorId = "",
                    itemId = parts[2].trim()
                )
                else -> null
            }
            "dm", "message" -> when {
                parts.size >= 4 -> ParsedBookmarkKey(
                    kind = "post",
                    service = parts[1].trim().ifBlank { "onlyfans" }.lowercase(Locale.US),
                    creatorId = parts[2].trim(),
                    itemId = parts.drop(3).joinToString(joiner).trim(),
                    isDm = true
                )
                parts.size == 3 -> ParsedBookmarkKey(
                    kind = "post",
                    service = parts[1].trim().ifBlank { "onlyfans" }.lowercase(Locale.US),
                    creatorId = "",
                    itemId = parts[2].trim(),
                    isDm = true
                )
                else -> null
            }
            else -> {
                val service = first.ifBlank { "onlyfans" }
                val second = parts[1].trim()
                if (second.isEmpty()) return null
                when {
                    parts.size == 2 -> ParsedBookmarkKey("creator", service, second, second)
                    parts.size == 3 && second.lowercase(Locale.US) in setOf("post", "dm", "message") -> {
                        val pid = parts[2].trim()
                        if (pid.isEmpty()) null
                        else ParsedBookmarkKey("post", service, "", pid, isDm = !second.equals("post", ignoreCase = true))
                    }
                    parts.size >= 4 && parts[2].trim().lowercase(Locale.US) in setOf("post", "dm", "message") -> {
                        val pid = parts.drop(3).joinToString(joiner).trim()
                        if (pid.isEmpty()) null
                        else ParsedBookmarkKey("post", service, second, pid, isDm = !parts[2].trim().equals("post", ignoreCase = true))
                    }
                    else -> {
                        val pid = parts.drop(2).joinToString(joiner).trim()
                        if (pid.isEmpty()) null
                        else ParsedBookmarkKey("post", service, second, pid)
                    }
                }
            }
        }
    }

    internal data class SvelteKitBookmarksPage(
        val snapshot: OnlyhavenBookmarksSnapshot,
        val total: Int,
        val rawItemCount: Int,
        val isRedirect: Boolean,
        val hasDataNode: Boolean
    )

    private fun unflattenDevalueArray(
        values: JSONArray?,
        chunks: Map<Int, JSONArray>
    ): Any? {
        if (values == null || values.length() == 0) return null
        val len = values.length()
        val resolved = arrayOfNulls<Any?>(len)
        val done = BooleanArray(len)
        val visiting = BooleanArray(len)

        fun hydrate(index: Int, depth: Int): Any {
            if (depth > 48) return JSONObject.NULL
            if (index == -5) return 0
            if (index < 0 || index >= len) return JSONObject.NULL
            if (done[index]) return resolved[index] ?: JSONObject.NULL
            if (visiting[index]) return JSONObject.NULL
            visiting[index] = true

            val raw = values.opt(index)
            val result: Any = when (raw) {
                null, JSONObject.NULL -> JSONObject.NULL
                is Boolean, is Number, is String -> raw
                is JSONArray -> {
                    val first = if (raw.length() > 0) raw.opt(0) else null
                    if (first is String) {
                        when (first) {
                            "Date", "BigInt", "URL", "RegExp" -> raw.opt(1) ?: JSONObject.NULL
                            "Set" -> JSONArray().apply {
                                for (i in 1 until raw.length()) {
                                    val idx = (raw.opt(i) as? Number)?.toInt() ?: continue
                                    put(hydrate(idx, depth + 1))
                                }
                            }
                            "Map" -> JSONObject().apply {
                                var i = 1
                                while (i + 1 < raw.length()) {
                                    val kIdx = (raw.opt(i) as? Number)?.toInt()
                                    val vIdx = (raw.opt(i + 1) as? Number)?.toInt()
                                    if (kIdx != null && vIdx != null) {
                                        put(hydrate(kIdx, depth + 1).toString(), hydrate(vIdx, depth + 1))
                                    }
                                    i += 2
                                }
                            }
                            "Promise" -> {
                                val chunkId = (raw.opt(1) as? Number)?.toInt() ?: -1
                                val chunkArr = chunks[chunkId]
                                if (chunkArr != null) {
                                    unflattenDevalueArray(chunkArr, chunks) ?: JSONObject.NULL
                                } else {
                                    JSONObject.NULL
                                }
                            }
                            else -> raw.opt(1) ?: JSONObject.NULL
                        }
                    } else {
                        JSONArray().apply {
                            for (i in 0 until raw.length()) {
                                val el = raw.opt(i)
                                if (el is Number) {
                                    put(hydrate(el.toInt(), depth + 1))
                                } else if (el != null) {
                                    put(el)
                                } else {
                                    put(JSONObject.NULL)
                                }
                            }
                        }
                    }
                }
                is JSONObject -> {
                    val out = JSONObject()
                    val keys = raw.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = raw.opt(k)
                        if (v is Number) {
                            out.put(k, hydrate(v.toInt(), depth + 1))
                        } else if (v != null) {
                            out.put(k, v)
                        } else {
                            out.put(k, JSONObject.NULL)
                        }
                    }
                    out
                }
                else -> JSONObject.NULL
            }
            visiting[index] = false
            done[index] = true
            resolved[index] = result
            return result
        }

        return hydrate(0, 0)
    }

    internal fun parseSvelteKitBookmarksDataJson(
        rawBody: String,
        defaultItemType: String? = null
    ): SvelteKitBookmarksPage {
        val empty = OnlyhavenBookmarksSnapshot(emptyList(), emptyList(), emptySet(), emptySet())
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
            return SvelteKitBookmarksPage(empty, 0, 0, isRedirect = false, hasDataNode = false)
        }

        val lines = trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("{") }
            .toList()
        if (lines.isEmpty()) {
            return SvelteKitBookmarksPage(empty, 0, 0, isRedirect = false, hasDataNode = false)
        }

        var primaryObj: JSONObject? = null
        val chunks = HashMap<Int, JSONArray>()
        for (line in lines) {
            val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
            when (obj.optCleanString("type")) {
                "redirect" -> return SvelteKitBookmarksPage(empty, 0, 0, isRedirect = true, hasDataNode = false)
                "chunk" -> {
                    val id = obj.optInt("id", -1)
                    val data = obj.optJSONArray("data")
                    if (id >= 0 && data != null) chunks[id] = data
                }
                "data" -> if (primaryObj == null) primaryObj = obj
            }
        }
        val root = primaryObj ?: return SvelteKitBookmarksPage(empty, 0, 0, isRedirect = false, hasDataNode = false)
        val nodes = root.optJSONArray("nodes") ?: return SvelteKitBookmarksPage(empty, 0, 0, isRedirect = false, hasDataNode = false)

        val creatorsByKey = LinkedHashMap<String, OnlyhavenCreator>()
        val postsByKey = LinkedHashMap<String, OnlyhavenSavedPost>()
        val creatorKeys = LinkedHashSet<String>()
        val postKeys = LinkedHashSet<String>()
        var total = 0
        var rawItemCount = 0
        var hasDataNode = false

        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optCleanString("type") != "data") continue
            val dataArr = node.optJSONArray("data") ?: continue
            val decoded = unflattenDevalueArray(dataArr, chunks) as? JSONObject ?: continue
            val hasBookmarkPayload = decoded.has("creators") || decoded.has("posts") ||
                decoded.has("dms") || decoded.has("messages") ||
                decoded.has("items") || decoded.has("bookmarks")
            if (!hasBookmarkPayload) continue
            hasDataNode = true

            total = maxOf(total, decoded.optInt("total", 0))
            val snap = parseBookmarksJsonObject(decoded, defaultItemType = defaultItemType)
            rawItemCount += snap.creators.size + snap.posts.size
            snap.creators.forEach { c ->
                val k = creatorMapKey(c.service, c.id)
                val existing = creatorsByKey[k]
                creatorsByKey[k] = if (existing == null) c else mergeCreator(existing, c)
            }
            snap.posts.forEach { p ->
                val k = p.id.lowercase(Locale.US)
                val existing = postsByKey[k]
                postsByKey[k] = if (existing == null) p else mergeSavedPost(existing, p)
            }
            creatorKeys.addAll(snap.creatorKeys)
            postKeys.addAll(snap.postKeys)
        }

        return SvelteKitBookmarksPage(
            snapshot = OnlyhavenBookmarksSnapshot(
                creators = creatorsByKey.values.toList(),
                posts = postsByKey.values.toList(),
                creatorKeys = creatorKeys,
                postKeys = postKeys
            ),
            total = total,
            rawItemCount = rawItemCount,
            isRedirect = false,
            hasDataNode = hasDataNode
        )
    }

    suspend fun exportAccountBookmarks(): Result<OnlyhavenBookmarksSnapshot> =
        withContext(Dispatchers.IO) {
            try {
                syncCookieManagerToOkHttp(WEB_BASE_URL)
                val creatorsByKey = LinkedHashMap<String, OnlyhavenCreator>()
                val postsByKey = LinkedHashMap<String, OnlyhavenSavedPost>()
                val creatorKeys = LinkedHashSet<String>()
                val postKeys = LinkedHashSet<String>()
                var sawAuthError = false
                var sawAnySuccessfulResponse = false
                var sawAnyOkHttpSuccess = false
                var webViewFallbacksUsed = 0
                val maxWebViewFallbacks = 6

                fun mergeSnapshot(snapshot: OnlyhavenBookmarksSnapshot): Int {
                    var added = 0
                    snapshot.creators.forEach { c ->
                        val key = creatorMapKey(c.service, c.id)
                        val existing = creatorsByKey[key]
                        if (existing == null) {
                            creatorsByKey[key] = c
                            added++
                        } else {
                            creatorsByKey[key] = mergeCreator(existing, c)
                        }
                        creatorKeys.add("${c.service.ifBlank { "onlyfans" }}_${c.id}")
                    }
                    snapshot.posts.forEach { p ->
                        val pid = p.mediaItem.postId.ifBlank { p.mediaItem.id }
                        val service = p.creatorService.ifBlank { "onlyfans" }
                        val key = if (service.isNotBlank() && pid.isNotBlank()) {
                            "${service.lowercase(Locale.US)}_${pid.lowercase(Locale.US)}"
                        } else {
                            p.id.lowercase(Locale.US)
                        }
                        val existing = postsByKey[key]
                        if (existing == null) {
                            postsByKey[key] = p
                            added++
                        } else {
                            postsByKey[key] = mergeSavedPost(existing, p)
                        }
                        postKeys.add(if (service.isNotBlank() && pid.isNotBlank()) "${service}_$pid" else p.id)
                    }
                    creatorKeys.addAll(snapshot.creatorKeys)
                    postKeys.addAll(snapshot.postKeys)
                    return added
                }

                // 0. Consume fresh prefetched JSON from Browser Sign-In WebView if available (< 30s)
                val cachedJson = cachedWebViewBookmarksJson
                if (!cachedJson.isNullOrBlank() && (System.currentTimeMillis() - cachedWebViewBookmarksAtMs) < 30_000L) {
                    cachedWebViewBookmarksJson = null
                    val parsedCached = if (cachedJson.contains("\"nodes\"")) {
                        runCatching { parseSvelteKitBookmarksDataJson(cachedJson).snapshot }.getOrNull()
                    } else {
                        runCatching { parseBookmarksExportJson(cachedJson) }.getOrNull()
                    }
                    parsedCached?.let { snap ->
                        if (snap.creators.isNotEmpty() || snap.posts.isNotEmpty()) {
                            sawAnySuccessfulResponse = true
                            mergeSnapshot(snap)
                        }
                    }
                }

                // 1. Primary hydrated SvelteKit __data.json pages (returns full CreatorRow / PostRow / DmRow with attachments)
                var svelteKitAuthBlocked = false
                var creatorsCompleteFromSvelteKit = false
                var postsCompleteFromSvelteKit = false

                suspend fun fetchSvelteKitSection(
                    path: String,
                    primaryPageParam: String,
                    defaultItemType: String
                ): Boolean {
                    if (svelteKitAuthBlocked) return false
                    var activeParam = primaryPageParam
                    var sectionTotal = 0
                    var sectionSeen = 0
                    var gotAnyPage = false
                    for (page in 1..20) {
                        val pageUrl = if (page == 1) {
                            "$WEB_BASE_URL$path"
                        } else {
                            "$WEB_BASE_URL$path?$activeParam=$page"
                        }
                        val allowWv = !svelteKitAuthBlocked &&
                            webViewFallbacksUsed < maxWebViewFallbacks &&
                            (page == 1 || (!sawAnyOkHttpSuccess && page <= 3))
                        val resp = executeAuthenticatedGet(
                            url = pageUrl,
                            referer = BOOKMARKS_PAGE_URL,
                            allowWebViewFallback = allowWv
                        )
                        if (resp.fromWebView) webViewFallbacksUsed++
                        if (resp.status == 401 || resp.status == 403 || isSvelteKitRedirect(resp.body)) {
                            sawAuthError = true
                            if (allowWv) svelteKitAuthBlocked = true
                            break
                        }
                        if (resp.status !in 200..299 || resp.body.isBlank() || resp.body.trimStart().startsWith("<")) {
                            break
                        }
                        if (!resp.fromWebView) sawAnyOkHttpSuccess = true
                        sawAnySuccessfulResponse = true

                        var parsed = runCatching {
                            parseSvelteKitBookmarksDataJson(resp.body, defaultItemType = defaultItemType)
                        }.getOrNull() ?: break
                        if (parsed.isRedirect) {
                            sawAuthError = true
                            if (allowWv) svelteKitAuthBlocked = true
                            break
                        }
                        if (parsed.hasDataNode) gotAnyPage = true
                        var added = mergeSnapshot(parsed.snapshot)

                        // If page 2 returned only duplicates using cpage/ppage/dpage, retry once with standard "page" param.
                        if (page == 2 && added == 0 && parsed.rawItemCount > 0 && activeParam != "page") {
                            val altUrl = "$WEB_BASE_URL$path?page=$page"
                            val altResp = executeAuthenticatedGet(
                                url = altUrl,
                                referer = BOOKMARKS_PAGE_URL,
                                allowWebViewFallback = false
                            )
                            if (altResp.status in 200..299 && altResp.body.isNotBlank() && !isSvelteKitRedirect(altResp.body)) {
                                val altParsed = runCatching {
                                    parseSvelteKitBookmarksDataJson(altResp.body, defaultItemType = defaultItemType)
                                }.getOrNull()
                                if (altParsed != null && !altParsed.isRedirect) {
                                    val altAdded = mergeSnapshot(altParsed.snapshot)
                                    if (altAdded > 0) {
                                        activeParam = "page"
                                        parsed = altParsed
                                        added = altAdded
                                    }
                                }
                            }
                        }

                        sectionSeen += parsed.rawItemCount
                        if (parsed.total > 0) sectionTotal = maxOf(sectionTotal, parsed.total)
                        if (parsed.rawItemCount == 0 || (page > 1 && added == 0)) break
                        if (sectionTotal > 0 && sectionSeen >= sectionTotal) return true
                    }
                    return gotAnyPage && sectionTotal > 0 && sectionSeen >= sectionTotal
                }

                creatorsCompleteFromSvelteKit = fetchSvelteKitSection(
                    path = "/account/bookmarks/creators/__data.json",
                    primaryPageParam = "cpage",
                    defaultItemType = "creator"
                )
                postsCompleteFromSvelteKit = fetchSvelteKitSection(
                    path = "/account/bookmarks/posts/__data.json",
                    primaryPageParam = "ppage",
                    defaultItemType = "post"
                )
                fetchSvelteKitSection(
                    path = "/account/bookmarks/messages/__data.json",
                    primaryPageParam = "dpage",
                    defaultItemType = "dm"
                )
                if (creatorsByKey.isEmpty() && postsByKey.isEmpty() && !svelteKitAuthBlocked) {
                    val overviewResp = executeAuthenticatedGet(
                        url = "$BOOKMARKS_PAGE_URL/__data.json",
                        referer = BOOKMARKS_PAGE_URL,
                        allowWebViewFallback = webViewFallbacksUsed < maxWebViewFallbacks
                    )
                    if (overviewResp.fromWebView) webViewFallbacksUsed++
                    if (overviewResp.status == 401 || overviewResp.status == 403 || isSvelteKitRedirect(overviewResp.body)) {
                        sawAuthError = true
                    } else if (overviewResp.status in 200..299 && overviewResp.body.isNotBlank()) {
                        if (!overviewResp.fromWebView) sawAnyOkHttpSuccess = true
                        sawAnySuccessfulResponse = true
                        runCatching { parseSvelteKitBookmarksDataJson(overviewResp.body) }.getOrNull()?.let { page ->
                            if (!page.isRedirect) mergeSnapshot(page.snapshot)
                        }
                    }
                }

                // 2. /api/v1/bookmarks/export (Kemono-style export for full coverage)
                val exportResp = executeAuthenticatedGet(
                    url = "$WEB_BASE_URL/api/v1/bookmarks/export",
                    referer = BOOKMARKS_PAGE_URL,
                    allowWebViewFallback = !sawAnyOkHttpSuccess && webViewFallbacksUsed < maxWebViewFallbacks && !svelteKitAuthBlocked
                )
                if (exportResp.fromWebView) webViewFallbacksUsed++
                if (exportResp.status == 401 || exportResp.status == 403) {
                    sawAuthError = true
                } else if (exportResp.status in 200..299 && exportResp.body.isNotBlank() && !exportResp.body.trimStart().startsWith("<")) {
                    if (!exportResp.fromWebView) sawAnyOkHttpSuccess = true
                    sawAnySuccessfulResponse = true
                    runCatching { parseBookmarksExportJson(exportResp.body) }.getOrNull()?.let(::mergeSnapshot)
                }

                // 3. Paginated /api/v1/bookmarks endpoints (cum.st FeedLimit clamps n to 50)
                val pagedEndpoints = buildList {
                    if (!creatorsCompleteFromSvelteKit || !postsCompleteFromSvelteKit) {
                        add("$WEB_BASE_URL/api/v1/bookmarks" to null)
                    }
                    if (!creatorsCompleteFromSvelteKit) {
                        add("$WEB_BASE_URL/api/v1/bookmarks?type=creators" to "creator")
                    }
                    if (!postsCompleteFromSvelteKit) {
                        add("$WEB_BASE_URL/api/v1/bookmarks?type=posts" to "post")
                    }
                }
                val pageLimit = 50
                for ((baseEndpoint, defaultType) in pagedEndpoints) {
                    val separator = if (baseEndpoint.contains("?")) "&" else "?"
                    var offset = 0
                    for (pageIdx in 0 until 20) {
                        val pageUrl = "$baseEndpoint${separator}o=$offset&n=$pageLimit"
                        val resp = executeAuthenticatedGet(
                            url = pageUrl,
                            referer = BOOKMARKS_PAGE_URL,
                            allowWebViewFallback = pageIdx == 0 && !sawAnyOkHttpSuccess && !sawAnySuccessfulResponse && webViewFallbacksUsed < maxWebViewFallbacks
                        )
                        if (resp.fromWebView) webViewFallbacksUsed++
                        if (resp.status == 401 || resp.status == 403) {
                            sawAuthError = true
                            break
                        }
                        if (resp.status !in 200..299 || resp.body.isBlank() || resp.body.trimStart().startsWith("<")) {
                            break
                        }
                        if (!resp.fromWebView) sawAnyOkHttpSuccess = true
                        sawAnySuccessfulResponse = true
                        val rootObj = runCatching {
                            val trimmed = resp.body.trim()
                            if (trimmed.startsWith("{")) JSONObject(trimmed) else null
                        }.getOrNull()
                        val reportedTotal = rootObj?.optInt("total", 0)
                            ?: rootObj?.optJSONObject("data")?.optInt("total", 0)
                            ?: 0
                        val parsed = runCatching {
                            if (rootObj != null) parseBookmarksJsonObject(rootObj, defaultItemType = defaultType)
                            else parseBookmarksExportJson(resp.body)
                        }.getOrNull() ?: break
                        val addedCount = mergeSnapshot(parsed)
                        val rawCount = parsed.creators.size + parsed.posts.size
                        if (rawCount == 0 || (pageIdx > 0 && addedCount == 0)) break
                        offset += rawCount
                        if (reportedTotal > 0 && offset >= reportedTotal) break
                        if (reportedTotal <= 0 && rawCount < 20) break
                    }
                }

                // 4. Keys endpoint (/api/v1/bookmarks?keys=1) to catch any creator/post keys omitted by export
                val keysResp = executeAuthenticatedGet(
                    url = "$WEB_BASE_URL/api/v1/bookmarks?keys=1",
                    referer = BOOKMARKS_PAGE_URL,
                    allowWebViewFallback = !sawAnySuccessfulResponse && webViewFallbacksUsed < maxWebViewFallbacks
                )
                if (keysResp.fromWebView) webViewFallbacksUsed++
                if (keysResp.status == 401 || keysResp.status == 403) {
                    sawAuthError = true
                } else if (keysResp.status in 200..299 && keysResp.body.isNotBlank() && !keysResp.body.trimStart().startsWith("<")) {
                    sawAnySuccessfulResponse = true
                    runCatching {
                        val arr = JSONObject(keysResp.body).optJSONArray("keys") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val rawKey = arr.optString(i, "").trim()
                            if (rawKey.isEmpty()) continue
                            val parsedKey = parseBookmarkKey(rawKey) ?: continue
                            val normalized = rawKey.replace(':', '_')
                            if (parsedKey.kind == "post") {
                                val mapKey = "${parsedKey.service}_${parsedKey.itemId.lowercase(Locale.US)}"
                                postKeys.add("${parsedKey.service}_${parsedKey.itemId}")
                                postKeys.add(normalized)
                                val stub = buildStubSavedPost(
                                    service = parsedKey.service,
                                    creatorId = parsedKey.creatorId,
                                    postId = parsedKey.itemId,
                                    isDm = parsedKey.isDm
                                )
                                val existing = postsByKey[mapKey]
                                postsByKey[mapKey] = if (existing == null) stub else mergeSavedPost(existing, stub)
                            } else {
                                val cKey = creatorMapKey(parsedKey.service, parsedKey.itemId)
                                creatorKeys.add("${parsedKey.service}_${parsedKey.itemId}")
                                if (!creatorsByKey.containsKey(cKey) && !postsByKey.containsKey(cKey)) {
                                    creatorsByKey[cKey] = OnlyhavenCreator(
                                        id = parsedKey.itemId,
                                        name = parsedKey.itemId,
                                        displayName = parsedKey.itemId,
                                        service = parsedKey.service,
                                        profileUrl = "$WEB_BASE_URL/creators/${parsedKey.service}/${parsedKey.itemId}?display=collages",
                                        avatarUrl = "$IMG_BASE/creator/${parsedKey.service}/${parsedKey.itemId}/avatar.webp",
                                        headerUrl = "$IMG_BASE/creator/${parsedKey.service}/${parsedKey.itemId}/header.webp",
                                        savedAt = System.currentTimeMillis()
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. HTML fallback if API returned nothing yet
                if (creatorsByKey.isEmpty() && postsByKey.isEmpty() && !svelteKitAuthBlocked) {
                    val htmlUrls = listOf(
                        BOOKMARKS_PAGE_URL,
                        "$BOOKMARKS_PAGE_URL/creators",
                        "$BOOKMARKS_PAGE_URL/posts"
                    )
                    for (htmlUrl in htmlUrls) {
                        val pageResp = executeAuthenticatedGet(
                            url = htmlUrl,
                            referer = WEB_BASE_URL,
                            accept = "text/html,application/xhtml+xml",
                            allowWebViewFallback = webViewFallbacksUsed < maxWebViewFallbacks
                        )
                        if (pageResp.fromWebView) webViewFallbacksUsed++
                        if (pageResp.status in 200..299 && pageResp.body.isNotBlank()) {
                            sawAnySuccessfulResponse = true
                            mergeSnapshot(parseBookmarksHtmlFallback(pageResp.body))
                        }
                    }
                }

                if (!sawAnySuccessfulResponse && sawAuthError && creatorsByKey.isEmpty() && postsByKey.isEmpty()) {
                    return@withContext Result.failure(OnlyhavenAuthRequiredException())
                }

                // 6. Hydrate ALL placeholder-named creators + bounded metadata refresh, then cross-fill & hydrate stub posts
                val hydratedCreators = hydrateMissingCreators(
                    creators = creatorsByKey.values.toList(),
                    includeMetadataRefresh = true,
                    metadataRefreshCap = 40
                )
                hydratedCreators.forEach { (k, enriched) ->
                    val existing = creatorsByKey[k]
                    creatorsByKey[k] = if (existing == null) enriched else mergeCreator(existing, enriched)
                }

                // Cross-populate post creator names from hydrated creators without extra network requests
                postsByKey.entries.forEach { (k, post) ->
                    if (post.creatorId.isNotBlank() &&
                        (isPlaceholderPostCreatorName(post.creatorName, post.creatorId) ||
                            isPlaceholderPostCreatorName(post.creatorDisplayName, post.creatorId))
                    ) {
                        val creator = creatorsByKey[creatorMapKey(post.creatorService, post.creatorId)]
                        if (creator != null) {
                            postsByKey[k] = post.copy(
                                creatorName = if (!isPlaceholderCreatorName(creator.name, creator.id)) creator.name else post.creatorName,
                                creatorDisplayName = if (!isPlaceholderCreatorName(creator.displayName, creator.id)) creator.displayName
                                else if (!isPlaceholderCreatorName(creator.name, creator.id)) creator.name
                                else post.creatorDisplayName,
                                creatorAvatarUrl = pickBetterMediaUrl(post.creatorAvatarUrl, creator.avatarUrl)
                            )
                        }
                    }
                }

                val hydratedPosts = hydrateMissingPosts(
                    posts = postsByKey.values.toList(),
                    mediaHydrationCap = 200,
                    metadataRefreshCap = 40
                )
                hydratedPosts.forEach { (k, enriched) ->
                    val existing = postsByKey[k]
                    postsByKey[k] = if (existing == null) enriched else mergeSavedPost(existing, enriched)
                }

                Result.success(
                    OnlyhavenBookmarksSnapshot(
                        creators = creatorsByKey.values.toList(),
                        posts = postsByKey.values.toList(),
                        creatorKeys = creatorKeys,
                        postKeys = postKeys
                    )
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Result.failure(e)
            }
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
        val resp = executePublicGet(url = url, referer = BOOKMARKS_PAGE_URL)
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
            val resp = executePublicGet(url = url, referer = BOOKMARKS_PAGE_URL)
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

    private fun buildStubSavedPost(
        service: String,
        creatorId: String,
        postId: String,
        caption: String? = null,
        savedAt: Long = System.currentTimeMillis(),
        isDm: Boolean = false
    ): OnlyhavenSavedPost {
        val cleanService = service.ifBlank { "onlyfans" }
        val key = "${cleanService}_$postId"
        val segment = if (isDm) "dm" else "post"
        val origUrl = when {
            creatorId.isNotBlank() -> "$WEB_BASE_URL/creators/$cleanService/$creatorId/$segment/$postId"
            PawchiveScraper.isPawchiveService(cleanService) -> "$BOOKMARKS_PAGE_URL/posts"
            else -> ""
        }
        return OnlyhavenSavedPost(
            id = key,
            mediaItem = OnlyhavenMediaItem(
                id = postId,
                sha256 = "",
                kind = "post",
                mimeType = "text/plain",
                originalFilename = "",
                width = 0,
                height = 0,
                durationMs = null,
                thumbnailUrl = "",
                originalUrl = origUrl,
                postCaption = caption,
                postId = postId,
                publishedAt = savedAt,
                postAttachments = emptyList()
            ),
            creatorId = creatorId,
            creatorName = creatorId.ifBlank { "Creator" },
            creatorDisplayName = creatorId.ifBlank { "Creator" },
            creatorService = cleanService,
            creatorAvatarUrl = if (creatorId.isNotBlank()) "$IMG_BASE/creator/$cleanService/$creatorId/avatar.webp" else "",
            savedAt = savedAt
        )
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
        val fallbackPageUrl = when {
            creatorId.isNotBlank() && postId.isNotBlank() -> "$WEB_BASE_URL/creators/$service/$creatorId/$segment/$postId"
            PawchiveScraper.isPawchiveService(service) -> "$BOOKMARKS_PAGE_URL/posts"
            else -> ""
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

    private fun parseBookmarksHtmlFallback(html: String): OnlyhavenBookmarksSnapshot {
        if (html.isBlank()) return OnlyhavenBookmarksSnapshot(emptyList(), emptyList(), emptySet(), emptySet())
        val creators = mutableListOf<OnlyhavenCreator>()
        val posts = mutableListOf<OnlyhavenSavedPost>()
        val creatorKeys = LinkedHashSet<String>()
        val postKeys = LinkedHashSet<String>()

        runCatching {
            val doc = Jsoup.parse(html, BOOKMARKS_PAGE_URL)
            doc.select("script").forEach { script ->
                val text = script.data()
                if (text.contains("\"creators\"") || text.contains("\"posts\"") || text.contains("\"bookmarks\"")) {
                    val jsonCandidate = text.trim()
                    if (jsonCandidate.startsWith("{") || jsonCandidate.startsWith("[")) {
                        runCatching { parseBookmarksExportJson(jsonCandidate) }.getOrNull()?.let { snap ->
                            creators.addAll(snap.creators)
                            posts.addAll(snap.posts)
                            creatorKeys.addAll(snap.creatorKeys)
                            postKeys.addAll(snap.postKeys)
                        }
                    }
                }
            }
            doc.select("a[href*='/creators/']").forEach { link ->
                val href = link.attr("href").trim()
                val postMatch = Regex("/creators/([^/]+)/([^/?#]+)/(post|dm)/([^/?#]+)").find(href)
                if (postMatch != null) {
                    val (srv, cid, seg, pid) = postMatch.destructured
                    val key = "${srv}_$pid"
                    postKeys.add(key)
                    posts.add(
                        buildStubSavedPost(
                            service = srv,
                            creatorId = cid,
                            postId = pid,
                            caption = link.text().trim().takeIf { it.isNotBlank() },
                            isDm = seg.equals("dm", ignoreCase = true)
                        )
                    )
                    return@forEach
                }
                val creatorMatch = Regex("/creators/([^/]+)/([^/?#]+)").find(href)
                if (creatorMatch != null) {
                    val (srv, cid) = creatorMatch.destructured
                    val label = link.text().trim().ifBlank { cid }
                    val key = "${srv}_$cid"
                    creatorKeys.add(key)
                    creators.add(
                        OnlyhavenCreator(
                            id = cid,
                            name = label,
                            displayName = label,
                            service = srv,
                            profileUrl = "$WEB_BASE_URL/creators/$srv/$cid?display=collages",
                            avatarUrl = "$IMG_BASE/creator/$srv/$cid/avatar.webp",
                            headerUrl = "$IMG_BASE/creator/$srv/$cid/header.webp",
                            savedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }

        return OnlyhavenBookmarksSnapshot(
            creators = creators.distinctBy { creatorMapKey(it.service, it.id) },
            posts = posts.distinctBy { it.id.lowercase(Locale.US) },
            creatorKeys = creatorKeys,
            postKeys = postKeys
        )
    }

    private fun isLikelyPostEntry(entry: JSONObject, defaultItemType: String? = null): Boolean {
        if (defaultItemType == "post" || defaultItemType == "dm") return true
        val type = entry.optCleanString("type").ifBlank { entry.optCleanString("kind") }
        val isExplicitCreator = type.equals("creator", ignoreCase = true) ||
            type.equals("user", ignoreCase = true) ||
            (entry.has("creator") &&
                !entry.has("post") &&
                !entry.has("dm") &&
                !entry.has("attachments") &&
                !entry.has("media") &&
                !entry.has("postId") &&
                !entry.has("post_id") &&
                !entry.has("dmId") &&
                !entry.has("captionText") &&
                !entry.has("contentText"))
        if (isExplicitCreator) return false
        if (defaultItemType == "creator") return false
        return type.lowercase(Locale.US) in setOf("post", "posts", "dm", "dms", "message", "messages", "image", "gif", "video", "media") ||
            entry.has("post") ||
            entry.has("dm") ||
            entry.has("attachments") ||
            entry.has("media") ||
            entry.has("files") ||
            entry.has("postId") ||
            entry.has("post_id") ||
            entry.has("dmId") ||
            entry.has("dm_id") ||
            entry.has("creatorId") ||
            entry.has("creator_id") ||
            entry.has("creatorExternalId") ||
            entry.has("captionText") ||
            entry.has("caption") ||
            entry.has("contentText") ||
            entry.has("published") ||
            (entry.has("user") && entry.has("id"))
    }

    internal fun parseBookmarksExportJson(rawJson: String): OnlyhavenBookmarksSnapshot {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) {
            return OnlyhavenBookmarksSnapshot(emptyList(), emptyList(), emptySet(), emptySet())
        }
        return if (trimmed.startsWith("[")) {
            val wrapper = JSONObject().put("items", JSONArray(trimmed))
            parseBookmarksJsonObject(wrapper)
        } else {
            parseBookmarksJsonObject(JSONObject(trimmed))
        }
    }

    private fun extractListFromField(container: JSONObject?, key: String): JSONArray? {
        if (container == null || !container.has(key) || container.isNull(key)) return null
        container.optJSONArray(key)?.let { return it }
        val nested = container.optJSONObject(key) ?: return null
        return nested.optJSONArray("items") ?: nested.optJSONArray(key)
    }

    private fun parseBookmarksJsonObject(
        rootObj: JSONObject,
        defaultItemType: String? = null
    ): OnlyhavenBookmarksSnapshot {
        val creatorsByKey = LinkedHashMap<String, OnlyhavenCreator>()
        val creatorKeys = LinkedHashSet<String>()
        val postsByKey = LinkedHashMap<String, OnlyhavenSavedPost>()
        val postKeys = LinkedHashSet<String>()

        fun addCreatorJson(c: JSONObject) {
            val target = c.optJSONObject("creator") ?: c
            val id = target.optCleanString("id")
                .ifBlank { target.optCleanString("user") }
                .ifBlank { target.optCleanString("creatorId") }
                .ifBlank { c.optCleanString("creatorId") }
            val service = target.optCleanString("service")
                .ifBlank { c.optCleanString("service", "onlyfans") }
                .ifBlank { "onlyfans" }
            if (id.isBlank()) return
            val name = target.optCleanString("name")
                .ifBlank { target.optCleanString("public_id") }
                .ifBlank { target.optCleanString("username") }
                .ifBlank { id }
            val displayName = target.optCleanString("displayName")
                .ifBlank { target.optCleanString("display_name") }
                .ifBlank { name }
            val updated = target.optLong("updated", 0L)
            val profileUrl = target.optCleanString("profileUrl")
                .ifBlank { "$WEB_BASE_URL/creators/$service/$id?display=collages" }
            val avatarUrl = target.optCleanString("avatarUrl").ifBlank {
                if (updated > 0L) "$IMG_BASE/creator/$service/$id/avatar.webp?v=$updated"
                else "$IMG_BASE/creator/$service/$id/avatar.webp"
            }
            val headerUrl = target.optCleanString("headerUrl").ifBlank {
                if (updated > 0L) "$IMG_BASE/creator/$service/$id/header.webp?v=$updated"
                else "$IMG_BASE/creator/$service/$id/header.webp"
            }
            val savedAt = parseTimestampMillis(target).takeIf { it > 0L }
                ?: parseTimestampMillis(c).takeIf { it > 0L }
                ?: System.currentTimeMillis()
            val entry = OnlyhavenCreator(
                id = id,
                name = name,
                displayName = displayName,
                service = service,
                profileUrl = profileUrl,
                avatarUrl = avatarUrl,
                headerUrl = headerUrl,
                postCount = target.optInt("postCount", target.optInt("post_count", 0)),
                videoCount = target.optInt("videoCount", target.optInt("video_count", 0)),
                imageCount = target.optInt("imageCount", target.optInt("image_count", 0)),
                favoritedCount = target.optInt("bookmarked", target.optInt("favorited", target.optInt("favoritedCount", 0))),
                savedAt = savedAt,
                gender = target.optCleanString("gender")
            )
            val mapKey = creatorMapKey(service, id)
            val existing = creatorsByKey[mapKey]
            creatorsByKey[mapKey] = if (existing == null) entry else mergeCreator(existing, entry)
            creatorKeys.add("${service}_$id")
        }

        fun addPostJson(p: JSONObject, isDmHint: Boolean = false) {
            val target = p.optJSONObject("post") ?: p.optJSONObject("dm") ?: p
            val rawType = p.optCleanString("type").ifBlank { target.optCleanString("type") }.lowercase(Locale.US)
            val isDm = isDmHint ||
                rawType in setOf("dm", "dms", "message", "messages") ||
                p.has("dm") ||
                (target.has("contentText") && !target.has("captionText") && !target.has("title"))
            val creatorObj = target.optJSONObject("creator") ?: p.optJSONObject("creator")
            val service = creatorObj.optCleanString("service")
                .ifBlank { target.optCleanString("service") }
                .ifBlank { target.optCleanString("creatorService") }
                .ifBlank { p.optCleanString("service", "onlyfans") }
                .ifBlank { "onlyfans" }
            val creatorId = creatorObj.optCleanString("id")
                .ifBlank { target.optCleanString("user") }
                .ifBlank { target.optCleanString("creatorId") }
                .ifBlank { target.optCleanString("creator_id") }
                .ifBlank { target.optCleanString("creatorExternalId") }
                .ifBlank { p.optCleanString("user") }
                .ifBlank { p.optCleanString("creatorId") }
                .ifBlank { p.optCleanString("creator_id") }
            val creatorName = creatorObj.optCleanString("name")
                .ifBlank { target.optCleanString("creatorName") }
                .ifBlank { target.optCleanString("creator_name") }
                .ifBlank { target.optCleanString("username") }
                .ifBlank { creatorId }
            val creatorDisplayName = creatorObj.optCleanString("displayName")
                .ifBlank { creatorObj.optCleanString("display_name") }
                .ifBlank { target.optCleanString("creatorDisplayName") }
                .ifBlank { creatorName }
            val creatorAvatarUrl = creatorObj.optCleanString("avatarUrl")
                .ifBlank { target.optCleanString("creatorAvatarUrl") }
                .ifBlank {
                    if (creatorId.isNotBlank()) "$IMG_BASE/creator/$service/$creatorId/avatar.webp" else ""
                }
            val parsedMedia = parsePostObject(target) ?: parseMinimalPostFallback(target, service, creatorId, isDm = isDm)
            val postId = parsedMedia.postId
                .ifBlank { target.optCleanString("id") }
                .ifBlank { target.optCleanString("postId") }
                .ifBlank { target.optCleanString("post_id") }
                .ifBlank { target.optCleanString("dmId") }
                .ifBlank { parsedMedia.id }
            if (postId.isBlank()) return
            val key = if (service.isNotBlank()) "${service}_$postId" else postId
            val savedAt = parseTimestampMillis(target).takeIf { it > 0L }
                ?: parseTimestampMillis(p).takeIf { it > 0L }
                ?: System.currentTimeMillis()
            val entry = OnlyhavenSavedPost(
                id = key,
                mediaItem = parsedMedia.copy(
                    postId = postId,
                    id = parsedMedia.id.ifBlank { postId }
                ),
                creatorId = creatorId,
                creatorName = creatorName.ifBlank { creatorId.ifBlank { "Creator" } },
                creatorDisplayName = creatorDisplayName.ifBlank { creatorName.ifBlank { creatorId.ifBlank { "Creator" } } },
                creatorService = service,
                creatorAvatarUrl = creatorAvatarUrl,
                savedAt = savedAt
            )
            val mapKey = key.lowercase(Locale.US)
            val existing = postsByKey[mapKey]
            postsByKey[mapKey] = if (existing == null) entry else mergeSavedPost(existing, entry)
            postKeys.add(key)
        }

        val dataObj = rootObj.optJSONObject("data") ?: rootObj

        val creatorsArr = extractListFromField(dataObj, "creators") ?: extractListFromField(rootObj, "creators")
        if (creatorsArr != null) {
            for (i in 0 until creatorsArr.length()) {
                creatorsArr.optJSONObject(i)?.let(::addCreatorJson)
            }
        }

        val postsArr = extractListFromField(dataObj, "posts") ?: extractListFromField(rootObj, "posts")
        if (postsArr != null) {
            for (i in 0 until postsArr.length()) {
                postsArr.optJSONObject(i)?.let { addPostJson(it, isDmHint = false) }
            }
        }

        val dmsArr = extractListFromField(dataObj, "dms")
            ?: extractListFromField(dataObj, "messages")
            ?: extractListFromField(rootObj, "dms")
            ?: extractListFromField(rootObj, "messages")
        if (dmsArr != null) {
            for (i in 0 until dmsArr.length()) {
                dmsArr.optJSONObject(i)?.let { addPostJson(it, isDmHint = true) }
            }
        }

        val combinedArr = extractListFromField(dataObj, "bookmarks")
            ?: extractListFromField(dataObj, "items")
            ?: extractListFromField(rootObj, "bookmarks")
            ?: extractListFromField(rootObj, "items")
        if (combinedArr != null) {
            for (i in 0 until combinedArr.length()) {
                val entry = combinedArr.optJSONObject(i) ?: continue
                if (isLikelyPostEntry(entry, defaultItemType = defaultItemType)) {
                    addPostJson(entry, isDmHint = defaultItemType == "dm")
                } else {
                    addCreatorJson(entry)
                }
            }
        }

        return OnlyhavenBookmarksSnapshot(
            creators = creatorsByKey.values.toList(),
            posts = postsByKey.values.toList(),
            creatorKeys = creatorKeys,
            postKeys = postKeys
        )
    }

    internal fun buildLocalBookmarksExportJson(
        creators: List<OnlyhavenCreator>,
        posts: List<OnlyhavenSavedPost>
    ): String {
        val creatorsArr = JSONArray()
        creators.forEach { c ->
            if (PawchiveScraper.isPawchiveCreator(c)) return@forEach
            creatorsArr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("service", c.service.ifBlank { "onlyfans" })
                    put("name", c.name)
                }
            )
        }
        val postsArr = JSONArray()
        posts.forEach { p ->
            if (PawchiveScraper.isPawchiveSavedPost(p)) return@forEach
            val pid = p.mediaItem.postId.ifBlank { p.mediaItem.id }
            if (pid.isBlank() || p.creatorId.isBlank()) return@forEach
            postsArr.put(
                JSONObject().apply {
                    put("id", pid)
                    put("user", p.creatorId)
                    put("service", p.creatorService.ifBlank { "onlyfans" })
                }
            )
        }
        return JSONObject().apply {
            put("creators", creatorsArr)
            put("posts", postsArr)
        }.toString()
    }

    suspend fun toggleRemoteCreatorBookmark(
        service: String,
        creatorId: String,
        bookmark: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val safeService = service.trim().lowercase(Locale.US).ifBlank { "onlyfans" }
        val safeId = creatorId.trim()
        if (safeId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing creator id"))
        }
        syncCookieManagerToOkHttp(WEB_BASE_URL)
        val url = "$WEB_BASE_URL/api/v1/${URLEncoder.encode(safeService, "UTF-8")}/user/${URLEncoder.encode(safeId, "UTF-8")}/bookmark"
        executeBookmarkMutation(url = url, bookmark = bookmark)
    }

    suspend fun toggleRemotePostBookmark(
        service: String,
        creatorId: String,
        postId: String,
        bookmark: Boolean,
        isDm: Boolean = false
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val safeService = service.trim().lowercase(Locale.US).ifBlank { "onlyfans" }
        val safeCreatorId = creatorId.trim()
        val safePostId = postId.trim()
        if (safeCreatorId.isBlank() || safePostId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing creator or post id"))
        }
        syncCookieManagerToOkHttp(WEB_BASE_URL)
        val segment = if (isDm) "dm" else "post"
        val url = "$WEB_BASE_URL/api/v1/${URLEncoder.encode(safeService, "UTF-8")}/user/" +
            "${URLEncoder.encode(safeCreatorId, "UTF-8")}/$segment/${URLEncoder.encode(safePostId, "UTF-8")}/bookmark"
        executeBookmarkMutation(url = url, bookmark = bookmark)
    }

    private suspend fun executeBookmarkMutation(url: String, bookmark: Boolean): Result<Boolean> {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("Origin", WEB_BASE_URL)
                .header("Referer", "$WEB_BASE_URL/creators")
                .header("User-Agent", effectiveUserAgent())
            if (bookmark) {
                builder.post("{}".toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.delete()
            }
            NetworkClient.okHttpClient.newCall(builder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401 || resp.code == 403) {
                    val wv = fetchViaCumStWebView(
                        url = url,
                        method = if (bookmark) "POST" else "DELETE",
                        jsonBody = if (bookmark) "{}" else null
                    )
                    if (wv != null && wv.status in 200..299) {
                        val flag = runCatching {
                            if (wv.body.isNotBlank()) JSONObject(wv.body).optBoolean("bookmarked", bookmark) else bookmark
                        }.getOrDefault(bookmark)
                        return Result.success(flag)
                    }
                    return Result.failure(OnlyhavenAuthRequiredException())
                }
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Bookmark request failed (HTTP ${resp.code})"))
                }
                val resultFlag = runCatching {
                    if (body.isNotBlank()) JSONObject(body).optBoolean("bookmarked", bookmark) else bookmark
                }.getOrDefault(bookmark)
                Result.success(resultFlag)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun importBookmarksJson(rawJson: String): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        try {
            syncCookieManagerToOkHttp(WEB_BASE_URL)
            val payload = JSONObject().apply { put("json", rawJson) }.toString()
            val req = Request.Builder()
                .url("$WEB_BASE_URL/api/v1/bookmarks/import")
                .header("Accept", "application/json")
                .header("Origin", WEB_BASE_URL)
                .header("Referer", BOOKMARKS_PAGE_URL)
                .header("User-Agent", effectiveUserAgent())
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val effectiveStatus: Int
                val effectiveBody: String
                if (resp.code == 401 || resp.code == 403) {
                    val wv = fetchViaCumStWebView(
                        url = "$WEB_BASE_URL/api/v1/bookmarks/import",
                        method = "POST",
                        jsonBody = payload
                    )
                    if (wv != null && wv.status > 0) {
                        effectiveStatus = wv.status
                        effectiveBody = wv.body
                    } else {
                        return@withContext Result.failure(OnlyhavenAuthRequiredException())
                    }
                } else {
                    effectiveStatus = resp.code
                    effectiveBody = body
                }
                if (effectiveStatus == 401 || effectiveStatus == 403) {
                    return@withContext Result.failure(OnlyhavenAuthRequiredException())
                }
                if (effectiveStatus !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Import failed (HTTP $effectiveStatus)"))
                }
                val obj = runCatching { JSONObject(effectiveBody) }.getOrNull()
                val imported = obj?.optInt("imported", 0) ?: 0
                val already = obj?.optInt("alreadyBookmarked", 0) ?: 0
                Result.success(imported to already)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }
}
