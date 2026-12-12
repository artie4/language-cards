package cards.offline

import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MainActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor=0xff51318b.toInt()
        val model=ViewModelProvider(this)[CardsModel::class.java]
        val init={ model.initialize { readOldCollection() } }
        setContent { CardsApp(model,init) }
        if(!model.ready) init()
    }
    // Use the original asset URL so WebView resolves the same localStorage origin.
    private suspend fun readOldCollection(): String? = suspendCancellableCoroutine { continuation ->
        val view=WebView(this)
        view.settings.javaScriptEnabled=true
        view.settings.domStorageEnabled=true
        view.webViewClient=object:WebViewClient() {
            override fun onPageFinished(v:WebView,url:String) {
                v.evaluateJavascript("[localStorage.getItem('languageCards')]") { result ->
                    if(continuation.isActive) {
                        try {
                            val data=JSONArray(result).get(0)
                            continuation.resume(if(data==JSONObject.NULL) null else data as String)
                        } catch(e:Exception) { continuation.resumeWithException(e) }
                    }
                    v.destroy()
                }
            }
        }
        view.loadUrl("file:///android_asset/index.html")
    }
}
