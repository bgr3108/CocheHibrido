package com.bgr3108.kilonom.ui.screens

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.locationbutton.LocationButton
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bgr3108.kilonom.chargers.ChargerCacheDatabase
import com.bgr3108.kilonom.chargers.ChargerCacheMetadataEntity
import com.bgr3108.kilonom.chargers.ChargerRepository
import com.bgr3108.kilonom.chargers.StationsContentType
import com.bgr3108.kilonom.stations.StationCacheDatabase
import com.bgr3108.kilonom.stations.StationCacheMetadataEntity
import com.bgr3108.kilonom.stations.StationPreferencesStore
import com.bgr3108.kilonom.stations.StationRepository
import com.bgr3108.kilonom.testing.OperationTestActivity
import com.bgr3108.kilonom.viewmodel.StationsViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StationsLocationIntegrationTest {
    @Test fun officialViewIsAbsentBefore37AndReleasesOnRemovalOrRecreation() {
        var mounted by mutableStateOf(true)
        var grants = 0
        OperationTestActivity.content = {
            MaterialTheme { if (mounted) StationsPreciseLocationButton { grants++ } }
        }
        try {
            ActivityScenario.launch(OperationTestActivity::class.java).use { scenario ->
                var previous: LocationButton? = null
                scenario.onActivity { activity ->
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    previous = activity.window.decorView.findButton()
                    assertEquals(Build.VERSION.SDK_INT >= 37, previous != null)
                    mounted = false
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    assertNull(activity.window.decorView.findButton())
                    assertTrue(previous?.isAttachedToWindow != true)
                    mounted = true
                }
                scenario.recreate()
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity {
                    val restored = it.window.decorView.findButton()
                    assertEquals(Build.VERSION.SDK_INT >= 37, restored != null)
                    if (restored != null) assertNotSame(previous, restored)
                    assertEquals(0, grants)
                }
            }
        } finally { OperationTestActivity.content = null }
    }

    @Test fun secureButtonDenialDoesNotAutoRequestAndCanBeRetried() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(Build.VERSION.SDK_INT >= 37 &&
            instrumentation.targetContext.packageName == "com.bgr3108.kilonom.locationintegrationcheck")
        val grants = java.util.concurrent.atomic.AtomicInteger()
        OperationTestActivity.content = { MaterialTheme { StationsPreciseLocationButton { grants.incrementAndGet() } } }
        try {
            ActivityScenario.launch(OperationTestActivity::class.java).use { scenario ->
                val bounds = Rect()
                scenario.onActivity { activity ->
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    checkNotNull(activity.window.decorView.findButton()).getGlobalVisibleRect(bounds)
                }
                fun tapSecureButton() {
                    // The button is drawn by PermissionController, not by the Compose semantics tree.
                    instrumentation.uiAutomation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
                        .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
                }
                android.os.SystemClock.sleep(800)
                tapSecureButton()
                awaitText("com.android.permissioncontroller:id/dont_allow", click = true, resource = true)
                assertEquals(0, grants.get())
                android.os.SystemClock.sleep(500)
                tapSecureButton()
                awaitText("com.android.permissioncontroller:id/allow", click = true, resource = true)
                val end = android.os.SystemClock.elapsedRealtime() + 5_000
                while (grants.get() == 0 && android.os.SystemClock.elapsedRealtime() < end) android.os.SystemClock.sleep(50)
                assertEquals(1, grants.get())
            }
        } finally { OperationTestActivity.content = null }
    }

    @Test fun manualZoneOpensWithoutPermissionAndFiltersUnmountSecureSurface() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fuel = Room.inMemoryDatabaseBuilder(context, StationCacheDatabase::class.java).build()
        val chargers = Room.inMemoryDatabaseBuilder(context, ChargerCacheDatabase::class.java).build()
        val store = ViewModelStore()
        try {
            val now = System.currentTimeMillis()
            fuel.stationCacheDao().replaceCache(emptyList(), emptyList(), StationCacheMetadataEntity(downloadedAtMillis = now, sourceUpdatedAtMillis = null, sourceUrl = "test"))
            chargers.chargerCacheDao().replaceCache(emptyList(), emptyList(), ChargerCacheMetadataEntity(downloadedAtMillis = now, sourceUpdatedAtMillis = null, sourceUrl = "test"))
            val vm = StationsViewModel(
                StationRepository(fuel, fuel.stationCacheDao()) { error("Unexpected real refresh") },
                ChargerRepository(chargers, chargers.chargerCacheDao()) { error("Unexpected real refresh") },
                object : StationPreferencesStore {
                    override suspend fun hasSeenLocationIntro() = true
                    override suspend fun markLocationIntroSeen() = Unit
                    override suspend fun hasRequestedLocationPermission() = false
                    override suspend fun markLocationPermissionRequested() = error("Unexpected permission request")
                }
            )
            store.put("stations", vm)
            OperationTestActivity.content = { MaterialTheme { StationsScreen(PaddingValues(), vm) } }
            ActivityScenario.launch(OperationTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                for (source in StationsContentType.entries) {
                    scenario.onActivity { vm.selectContentType(source) }
                    kotlinx.coroutines.withTimeout(8.seconds) {
                        vm.uiState.first { it.contentType == source }
                    }
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    awaitText("Elegir zona")
                    awaitButtonPresence(scenario, Build.VERSION.SDK_INT >= 37)
                    awaitText("Elegir zona", click = true)
                    awaitText(if (source == StationsContentType.FUEL) "Filtros de estaciones" else "Filtros de cargadores")
                    awaitButtonPresence(scenario, false)
                    androidx.test.espresso.Espresso.pressBack()
                    awaitText("Elegir zona")
                }
            }
        } finally {
            OperationTestActivity.content = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
            fuel.close()
            chargers.close()
        }
    }

    private fun awaitButtonPresence(scenario: ActivityScenario<OperationTestActivity>, expected: Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + 8_000
        do {
            var present = false
            scenario.onActivity { present = it.window.decorView.findButton() != null }
            if (present == expected) return
            android.os.SystemClock.sleep(50)
        } while (android.os.SystemClock.elapsedRealtime() < end)
        error("El botón oficial no alcanzó el estado esperado: visible=$expected")
    }

    private fun awaitText(text: String, click: Boolean = false, resource: Boolean = false) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (resource) automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        val end = android.os.SystemClock.elapsedRealtime() + 8_000
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (if (resource) node.viewIdResourceName else node.text?.toString()) == text) return node
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        do {
            val node = find(automation.rootInActiveWindow)
            if (node != null) {
                if (!click) return
                val target = generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                if (target?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK.id) == true) return
            }
            android.os.SystemClock.sleep(50)
        } while (android.os.SystemClock.elapsedRealtime() < end)
        error("No se encontró el control visible: $text")
    }
}

private fun View.findButton(): LocationButton? {
    if (this is LocationButton) return this
    if (this is ViewGroup) for (index in 0 until childCount) getChildAt(index).findButton()?.let { return it }
    return null
}
