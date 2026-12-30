package com.bgr3108.kilonom.ui.screens

import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Calendar
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StationsSpanishDateTest {
    @Test fun spanishContextFormatsDateAndRespectsDeviceHourPreference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es-ES"))
        }
        val spanish = context.createConfigurationContext(configuration)
        val date = Calendar.getInstance().apply {
            set(2026, Calendar.MARCH, 25, 16, 37, 0)
            set(Calendar.MILLISECOND, 0)
        }.time
        val formattedDate = DateFormat.getDateFormat(spanish).format(date)
        val formattedTime = DateFormat.getTimeFormat(spanish).format(date)
        assertTrue("Fecha inesperada: $formattedDate", formattedDate.startsWith("25/3/") ||
            formattedDate.startsWith("25/03/"))
        assertTrue("Hora inesperada: $formattedTime", formattedTime.contains("37"))
        if (DateFormat.is24HourFormat(spanish)) {
            assertTrue("Debe usar 24 horas: $formattedTime", formattedTime.contains("16"))
        } else {
            assertTrue("Debe usar 12 horas: $formattedTime", formattedTime.contains("4"))
        }
    }
}
