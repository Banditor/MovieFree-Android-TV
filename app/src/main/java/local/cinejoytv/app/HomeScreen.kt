package local.cinejoytv.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

internal class HomeScreen(
    context: Context,
    address: CinejoyAddress,
    siteName: String,
    entries: List<Recent>,
    favoriteMedia: Set<Media>,
    showingFavorites: Boolean,
    restore: Media?,
    settingsInFocus: Boolean,
    collectionInFocus: Boolean,
    openSite: () -> Unit,
    changeCollection: () -> Unit,
    resume: (Recent) -> Unit,
    toggleFavorite: (Recent) -> Unit,
    remove: (Recent) -> Unit,
    settings: () -> Unit,
) : ScrollView(context) {
    private val touch = BuildConfig.TOUCH_UI
    private val columns = if (touch) (resources.configuration.screenWidthDp / 215).coerceIn(2, 4) else 4
    private val coverHeight = ((resources.configuration.screenWidthDp - (if (touch) 44 else 120)) * 9 / (columns * 16))
        .coerceIn(78, 148)
    private val cyan = 0xFF45F2FA.toInt()
    private val muted = 0xFFC7BDD7.toInt()

    init {
        isFillViewport = true
        isFocusable = false
        isVerticalScrollBarEnabled = false
        setBackgroundResource(R.drawable.home_background)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = LAYOUT_DIRECTION_RTL
            val edge = context.dp(if (touch) 16 else 38)
            setPaddingRelative(edge, context.dp(if (touch) 16 else 26), edge, edge)
        }
        addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val mark = ImageView(context).apply {
            setImageResource(R.drawable.moviefree_icon)
            background = context.panel(0xFF150729.toInt(), 28)
            clipToOutline = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val brand = context.label(context.getString(R.string.app_name), if (touch) 24f else 34f, bold = true).apply {
            layoutDirection = LAYOUT_DIRECTION_LTR
            textDirection = TEXT_DIRECTION_LTR
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(context.dp(12), 0, context.dp(12), 0)
        }
        val configure = if (touch) ImageButton(context).apply {
            id = View.generateViewId()
            setImageResource(R.drawable.tv_settings)
            contentDescription = "הגדרות"
            background = tapSurface(tileSurface())
            setPadding(context.dp(13), context.dp(13), context.dp(13), context.dp(13))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { settings() }
        } else context.action("הגדרות", run = settings).apply {
            background = tapSurface(tileSurface())
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.tv_settings, 0, 0, 0)
            compoundDrawablePadding = context.dp(8)
        }
        val iconSize = context.dp(if (touch) 38 else 49)
        header.addView(mark, LinearLayout.LayoutParams(iconSize, iconSize))
        header.addView(brand, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
        val settingsSize = if (touch) context.dp(48) else WRAP_CONTENT
        header.addView(configure, LinearLayout.LayoutParams(settingsSize, settingsSize))
        body.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (touch) {
            body.addView(context.action("פתיחת " + siteName, primary = true, run = openSite),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(16) })
            body.addView(context.action(if (showingFavorites) "חזרה לצפיות האחרונות" else "מועדפים",
                run = changeCollection), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = context.dp(8)
                })
        }

        val section = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val heading = if (showingFavorites) "מועדפי צפייה" else "10 הצפיות האחרונות"
        section.addView(context.label(heading, 21f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (entries.isNotEmpty() && !touch) {
            section.addView(context.label("לחיצה ארוכה על OK לאפשרויות צפייה", 13f, muted))
        }
        body.addView(section, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(23)
            bottomMargin = context.dp(12)
        })

        val open = if (touch) null else shortcut("כניסה ל־" + siteName, "▶", 0xFF4A1F76.toInt(), 0xFF21225A.toInt(), openSite)
        val collection = if (touch) null else if (showingFavorites) {
            shortcut("חזרה לצפיות האחרונות", "↶", 0xFF343362.toInt(), 0xFF252246.toInt(), changeCollection)
        } else {
            shortcut("מועדפים", "★", 0xFF5A194D.toInt(), 0xFF291744.toInt(), changeCollection)
        }
        val watchCards = entries.map { entry ->
            val favorite = entry.media in favoriteMedia
            val details = listOfNotNull(entry.media.episodeLabel, if (entry.finished) "הושלם" else clock(entry.position))
                .joinToString("  ·  ")
            card(entry.title, { resume(entry) }, details).apply {
                contentDescription = listOfNotNull(
                    entry.title, details, "מועדף".takeIf { favorite },
                ).joinToString(", ")
                val cover = cover(this)
                cover.place(ImageView(context).apply {
                    setImageResource(R.drawable.tv_play)
                    alpha = .32f
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, context.dp(31), context.dp(31), Gravity.CENTER)
                val poster = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                cover.place(poster, MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
                SitePosters.load(entry.poster, poster, address)
                if (favorite) {
                    val star = context.label("★", 15f, TvColor.accent, bold = true).apply {
                        gravity = Gravity.CENTER
                        background = context.panel(0xD824102F.toInt(), 8)
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    cover.place(star, context.dp(29), context.dp(25), Gravity.TOP or Gravity.START) {
                        marginStart = context.dp(6)
                        topMargin = context.dp(6)
                    }
                }
                val progress = context.progressBar().apply {
                    this.progress = (entry.position / entry.duration * max).roundToInt()
                }
                cover.place(progress, MATCH_PARENT, context.dp(6), Gravity.BOTTOM)
                val showOptions: () -> Unit = {
                    val options = if (favorite) "הסר ממועדפים" else "הוסף למועדפים"
                    val actions = if (showingFavorites) arrayOf(options) else arrayOf(options, "הסר מהצפיות האחרונות")
                    AlertDialog.Builder(context).setTitle(entry.title).setItems(actions) { _, index ->
                        if (index == 0) toggleFavorite(entry) else remove(entry)
                    }.show()
                }
                setOnLongClickListener { showOptions(); true }
                if (touch) {
                    val options = context.action("⋮", run = showOptions).apply {
                        textSize = 23f
                        setPadding(0, 0, 0, 0)
                        contentDescription = "אפשרויות צפייה עבור ${entry.title}"
                    }
                    cover.place(options, context.dp(48), context.dp(48), Gravity.TOP or Gravity.END)
                }
            }
        }
        val cards = listOfNotNull(open) + watchCards + listOfNotNull(collection)
        cards.chunked(columns).forEach { items ->
            val row = LinearLayout(context)
            body.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = context.dp(12)
            })
            repeat(columns) { column ->
                row.addView(items.getOrNull(column) ?: View(context), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (column > 0) marginStart = context.dp(12)
                })
            }
        }
        cards.forEachIndexed { index, tile ->
            val column = index % columns
            tile.nextFocusLeftId = if (column == columns - 1) tile.id else cards.getOrNull(index + 1)?.id ?: tile.id
            tile.nextFocusRightId = if (column == 0) tile.id else cards[index - 1].id
            tile.nextFocusUpId = if (index < columns) configure.id else cards[index - columns].id
            tile.nextFocusDownId = when {
                index + columns < cards.size -> cards[index + columns].id
                (index / columns + 1) * columns < cards.size -> cards.last().id
                else -> tile.id
            }
        }
        cards.firstOrNull()?.let { configure.nextFocusDownId = it.id }

        if (entries.isEmpty()) {
            val empty = if (showingFavorites && touch) "כדי לשמור כותר, פתח את אפשרויות הצפייה שלו ובחר מועדפים."
                else if (showingFavorites) "חזור לצפיות האחרונות והחזק OK על כרטיס כדי לשמור אותו."
                else "סרטים ופרקים שתצפה בהם יופיעו כאן."
            body.addView(context.label(empty, 16f, muted))
        }
        val selected = when {
            settingsInFocus -> configure
            restore != null -> entries.indexOfFirst { it.media == restore }.takeIf { it >= 0 }
                ?.let { watchCards[it] } ?: if (collectionInFocus) collection else open
            collectionInFocus -> collection
            else -> open
        }
        if (!touch) selected?.post { selected.requestFocus() }
    }

    private fun card(title: String, activate: () -> Unit, detail: String = "") = LinearLayout(context).apply {
        id = View.generateViewId()
        orientation = LinearLayout.VERTICAL
        background = tapSurface(tileSurface())
        val padding = context.dp(5)
        setPadding(padding, padding, padding, padding)
        isFocusable = true
        isFocusableInTouchMode = !touch
        setOnClickListener { activate() }
        contentDescription = title
        addView(context.label(title, 16f, bold = true).apply {
            textAlignment = TEXT_ALIGNMENT_VIEW_START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(context.dp(7), 0, context.dp(7), 0)
        }, MATCH_PARENT, context.dp(29))
        addView(context.label(detail, 12f, muted).apply {
            textAlignment = TEXT_ALIGNMENT_VIEW_START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(context.dp(7), 0, context.dp(7), 0)
        }, MATCH_PARENT, context.dp(18))
    }

    private fun tileSurface() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), context.panel(0xFF32204A.toInt(), 12, cyan))
        addState(intArrayOf(), context.panel(0xFF211732.toInt(), 12))
    }

    private fun cover(card: LinearLayout, top: Int = 0xFF352447.toInt(), bottom: Int = 0xFF251A36.toInt()) =
        FrameLayout(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
                cornerRadius = context.dp(8).toFloat()
            }
            clipToOutline = true
            card.addView(this, 0, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(coverHeight)))
        }

    private fun shortcut(title: String, symbol: String, top: Int, bottom: Int, activate: () -> Unit) =
        card(title, activate).apply {
            cover(this, top, bottom).place(context.label(symbol, 42f, cyan).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
        }
}

private object SitePosters {
    private val worker = Executors.newFixedThreadPool(2)
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(url: String, view: ImageView, address: CinejoyAddress) {
        val uri = runCatching { URI(url) }.getOrNull() ?: return
        if (!address.contains(url) && (uri.scheme != "https" || uri.host != "image.tmdb.org" ||
                uri.rawUserInfo != null || uri.port !in setOf(-1, 443))) return
        cache.get(url)?.let { view.setImageBitmap(it); return }
        worker.execute {
            val bitmap = runCatching {
                val connection = uri.toURL().openConnection() as HttpsURLConnection
                connection.connectTimeout = 3800
                connection.readTimeout = 4000
                connection.instanceFollowRedirects = false
                val bytes = try {
                    if (connection.responseCode != 200 || !connection.contentType.orEmpty().startsWith("image/")) {
                        return@runCatching null
                    }
                    connection.inputStream.use { stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var size = stream.read(buffer)
                        while (size > 0) {
                            if (output.size() + size > 2_000_000) return@runCatching null
                            output.write(buffer, 0, size)
                            size = stream.read(buffer)
                        }
                        output.toByteArray()
                    }
                } finally {
                    connection.disconnect()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..8000 || bounds.outHeight !in 1..8000) return@runCatching null
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (bounds.outWidth / inSampleSize > 800 || bounds.outHeight / inSampleSize > 800) {
                        inSampleSize *= 2
                    }
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            }.getOrNull() ?: return@execute
            cache.put(url, bitmap)
            view.post { if (view.isAttachedToWindow) view.setImageBitmap(bitmap) }
        }
    }
}
