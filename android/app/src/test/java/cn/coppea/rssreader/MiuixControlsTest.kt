package cn.coppea.rssreader

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import cn.coppea.rssreader.core.ui.resolveSecureKeyboardOptions
import org.junit.Assert.assertEquals
import org.junit.Test

class MiuixControlsTest {

    @Test
    fun defaultUnspecifiedKeyboardOptionsSwitchToPassword() {
        val resolved = resolveSecureKeyboardOptions(KeyboardOptions.Default)
        assertEquals(KeyboardType.Password, resolved.keyboardType)
        assertEquals(false, resolved.autoCorrectEnabled)
    }

    @Test
    fun textKeyboardOptionsSwitchToPassword() {
        val resolved = resolveSecureKeyboardOptions(
            KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        assertEquals(KeyboardType.Password, resolved.keyboardType)
        assertEquals(false, resolved.autoCorrectEnabled)
    }

    @Test
    fun explicitNonTextKeyboardTypeIsPreserved() {
        val custom = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.NumberPassword,
        )
        assertEquals(custom, resolveSecureKeyboardOptions(custom))
    }
}
