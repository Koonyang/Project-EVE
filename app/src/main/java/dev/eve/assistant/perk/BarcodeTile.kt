package dev.eve.assistant.perk

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** 빠른 설정의 "바코드" 버튼. 잠겨 있으면 풀고 나서 연다. */
class BarcodeTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    override fun onClick() = unlockAndRun(::open)

    @SuppressLint("StartActivityAndCollapseDeprecated") // 안드로이드 14 미만에는 이 방법뿐이다
    @Suppress("DEPRECATION")
    private fun open() {
        val i = BarcodeActivity.intent(this, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else startActivityAndCollapse(i)
    }
}
