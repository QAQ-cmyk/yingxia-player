package cn.yingxia.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.fragment.app.FragmentActivity
import cn.yingxia.player.core.PlayerCommand
import cn.yingxia.player.data.LibraryBackup
import cn.yingxia.player.ui.YingXiaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val graph get() = (application as YingXiaApplication).graph
    private val model: AppViewModel by viewModels { AppViewModel.Factory(graph) }
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) acceptShare(intent)
        setContent { YingXiaApp(model) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptShare(intent)
    }
    private fun acceptShare(incoming: Intent) {
        incoming.galleryShare(packageName, AppLocale.str(this, R.string.share_error_invalid))?.let { share ->
            if (incoming === intent) setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
            model.receiveShare(share, openDirectly = incoming.action == Intent.ACTION_VIEW)
        }
    }
    override fun onResume() { super.onResume(); model.refresh() }
    override fun onStop() {
        if (!isChangingConfigurations) {
            model.pauseSharePreparation()
            graph.vault.lock()
            graph.scope.launch { graph.player.execute(PlayerCommand.Pause) }
            graph.scope.launch(Dispatchers.IO) { LibraryBackup.clearShareCache(applicationContext) }
        }
        super.onStop()
    }
    override fun onDestroy() {
        if (isFinishing) {
            graph.vault.close()
            graph.scope.launch { graph.player.execute(PlayerCommand.Close) }
            graph.scope.launch(Dispatchers.IO) { LibraryBackup.clearShareCache(applicationContext) }
        }
        super.onDestroy()
    }
}
