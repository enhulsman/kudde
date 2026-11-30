package dev.kudde.android.testing

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import dev.kudde.android.MainActivity
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * A plain ComponentActivity declared with MainActivity's own `configChanges`
 * from the manifest, so Robolectric delivers a configuration change the way
 * Android delivers it to MainActivity: in place when the manifest handles it,
 * as a recreation when not. (MainActivity itself cannot start here: it loads
 * the uniffi bindings, see KuddeAppTest.)
 */
@Suppress("DEPRECATION") // getActivityInfo(_, Int): Robolectric 4.17 lacks the ComponentInfoFlags overload.
fun inPlaceActivity(night: Boolean = false): ActivityController<ComponentActivity> {
    val app = RuntimeEnvironment.getApplication()
    val main = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
    shadowOf(app.packageManager).addOrUpdateActivity(
        ActivityInfo().apply {
            name = ComponentActivity::class.java.name
            packageName = app.packageName
            configChanges = main.configChanges
        },
    )
    RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
    return Robolectric.buildActivity(ComponentActivity::class.java).setup()
}

/** The activity's configuration with its night bit set to [night]. */
fun ComponentActivity.withNight(night: Boolean): Configuration = Configuration(resources.configuration).apply {
    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
        (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
}

/** Light icons on both bars (for dark chrome) is false here; dark icons (light chrome) true. Status, navigation. */
fun ComponentActivity.lightBarAppearance(): Pair<Boolean, Boolean> {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    return controller.isAppearanceLightStatusBars to controller.isAppearanceLightNavigationBars
}
