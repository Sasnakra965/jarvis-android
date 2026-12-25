package fr.jarvis.montre

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import com.google.common.util.concurrent.ListenableFuture

private const val IMAGE = "micro"
private const val VERSION = "1"

/** Tuile « Parler à Jarvis » : un gros bouton micro, un appui et la montre écoute. */
class TuileService : TileService() {
    private fun <T> immediat(v: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c ->
        c.set(v)
        "jarvis"
    }

    override fun onTileRequest(requete: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ouvrir = ModifiersBuilders.Clickable.Builder()
            .setId("parler")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(packageName)
                        .setClassName(MontreActivity::class.java.name)
                        .build(),
                ).build(),
            ).build()
        val bouton = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(96f)).setHeight(dp(96f))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder().setBackground(
                    ModifiersBuilders.Background.Builder()
                        .setColor(argb(0xFF0E7C86.toInt()))
                        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(48f)).build())
                        .build(),
                ).build(),
            )
            .addContent(LayoutElementBuilders.Image.Builder().setResourceId(IMAGE).setWidth(dp(48f)).setHeight(dp(48f)).build())
            .build()
        val colonne = LayoutElementBuilders.Column.Builder()
            .addContent(bouton)
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(8f)).build())
            .addContent(
                LayoutElementBuilders.Text.Builder().setText("Parler à Jarvis")
                    .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(sp(15f)).setColor(argb(0xFFFFFFFF.toInt())).build())
                    .build(),
            ).build()
        // Toute la tuile est touchable : plus facile en marchant.
        val racine = LayoutElementBuilders.Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder().setClickable(ouvrir)
                    .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription("Parler à Jarvis").build())
                    .build(),
            )
            .addContent(colonne)
            .build()
        return immediat(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(racine))
                .build(),
        )
    }

    override fun onTileResourcesRequest(requete: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        immediat(
            ResourceBuilders.Resources.Builder()
                .setVersion(VERSION)
                .addIdToImageMapping(
                    IMAGE,
                    ResourceBuilders.ImageResource.Builder().setAndroidResourceByResId(
                        ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(R.drawable.ic_micro).build(),
                    ).build(),
                ).build(),
        )
}

/** Raccourci de cadran (« complication ») : le micro de Jarvis sur l'écran d'accueil de la montre. */
class CadranService : ComplicationDataSourceService() {
    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        listener.onComplicationData(donnees(request.complicationType, ouvrir()))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = donnees(type, null)

    private fun ouvrir(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent().setComponent(ComponentName(this, MontreActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun donnees(type: ComplicationType, action: PendingIntent?): ComplicationData? {
        val nom = PlainComplicationText.Builder("Parler à Jarvis").build()
        val icone = Icon.createWithResource(this, R.drawable.ic_micro)
        val image = MonochromaticImage.Builder(icone).build()
        return when (type) {
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(PlainComplicationText.Builder("Jarvis").build(), nom)
                    .setMonochromaticImage(image).setTapAction(action).build()
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(image, nom).setTapAction(action).build()
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData.Builder(SmallImage.Builder(icone, SmallImageType.ICON).build(), nom).setTapAction(action).build()
            else -> null
        }
    }
}
