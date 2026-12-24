package com.zpyin.tools.plugin.knowledge_map

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayInputStream

/** The page shown now, so that the view reloads only when one of these changes. */
private data class Shown(val path: String, val lang: Lang, val revision: Int)

/** Lessons redraw through their own (hidden) theme button; animations watch the attribute or the message. */
private fun themeScript(dark: Boolean): String {
    val name = if (dark) "dark" else "light"
    return "(function(){var r=document.documentElement,b=document.getElementById('th');if(r.getAttribute('data-theme')==='$name')return;" +
        "if(b)b.click();else{r.setAttribute('data-theme','$name');postMessage({kmTheme:'$name'},'*')}})()"
}

/**
 * Shows the body of one atlas page, whose formulas, sliders and drawings are JavaScript. Links to other pages
 * go to [onLink] as paths inside the atlas instead of loading here; `turn` for the previous / next page links.
 */
@SuppressLint("SetJavaScriptEnabled") // only runs the user's own imported files, without network, file or content access
@Composable
internal fun PageView(app: AppState, pages: Pages, path: String, dark: Boolean, modifier: Modifier, onLink: (path: String, turn: Boolean) -> Unit) {
    val link by rememberUpdatedState(onLink)
    val background = MaterialTheme.colorScheme.background.toArgb()
    var generation by remember { mutableIntStateOf(0) }
    key(generation) {
        var view by remember { mutableStateOf<WebView?>(null) }
        val loadedPath = remember { arrayOfNulls<String>(1) } // the page whose scroll position is the user's; null while loading
        AndroidView(
            modifier = modifier,
            factory = { context ->
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        builtInZoomControls = true
                        displayZoomControls = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            val reply = try { pages.reply(request.url.toString()) } catch (_: Exception) { null } // e.g. replaced by an import
                            return if (reply != null) WebResourceResponse(reply.type, "utf-8", reply.body)
                            else WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            val inside = Pages.path(request.url.toString())
                            if (inside != null) link(inside, request.url.getQueryParameter("turn") != null)
                            else if (request.hasGesture() && request.url.scheme in listOf("http", "https")) {
                                try { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: ActivityNotFoundException) { }
                            }
                            return true
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            val shown = view.tag as? Pair<*, *> ?: return
                            val page = Pages.path(url)
                            if (page != (shown.first as Shown).path) return // a page that was left before it finished
                            view.evaluateJavascript(themeScript(shown.second == true), null) // may have changed while loading
                            if (loadedPath[0] == null) app.scrolls[page]?.let { view.evaluateJavascript("if(!scrollY)scrollTo(0,$it)", null) }
                            loadedPath[0] = page
                        }

                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            generation++ // start over with a new view instead of taking the plugin down
                            return true
                        }
                    }
                    setOnScrollChangeListener { _, _, _, _, _ ->
                        // In CSS px, as scrollTo expects.
                        val page = loadedPath[0]
                        if (page != null) @Suppress("DEPRECATION") run { app.scrolls[page] = (scrollY / scale).toInt() }
                    }
                    view = this
                }
            },
            update = { web ->
                web.setBackgroundColor(background)
                val want = Shown(path, app.lang, app.revision)
                val had = web.tag as? Pair<*, *>
                if (had?.first != want) { loadedPath[0] = null; web.loadUrl(Pages.url(path, app.lang, dark)) }
                else if (had.second != dark) web.evaluateJavascript(themeScript(dark), null)
                web.tag = want to dark
            },
            onRelease = { it.destroy() },
        )
        // Animations and scripts stop as soon as the plugin is not in front.
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner, view) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) view?.onResume() else if (event == Lifecycle.Event.ON_PAUSE) view?.onPause()
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
    }
}
