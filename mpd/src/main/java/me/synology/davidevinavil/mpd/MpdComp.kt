package me.synology.davidevinavil.mpd

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/** Complicazione del quadrante: la nota musicale, un tocco apre il player. */
class MpdComp : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest) = data(request.complicationType,
        PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    override fun getPreviewData(type: ComplicationType) = data(type, null)

    private fun data(type: ComplicationType, tap: PendingIntent?): ComplicationData? {
        val img = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_note)).build()
        val d = PlainComplicationText.Builder("Apri il player MPD").build()
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(img, d).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(PlainComplicationText.Builder("MPD").build(), d).setMonochromaticImage(img).setTapAction(tap).build()
            else -> null
        }
    }
}
