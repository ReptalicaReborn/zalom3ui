package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenPrivacyTest {
    @Test fun everythingIsOffByDefault() {
        assertEquals(ScreenPrivacy(false, false, false, false), ScreenPrivacy())
    }

    @Test fun namesAreUntouchedUnlessHidden() {
        assertEquals("Mai", displayChatName("Mai", isGroup = false, hide = false))
        assertEquals("Team", displayChatName("Team", isGroup = true, hide = false))
    }

    @Test fun hiddenNamesGiveNoHintBeyondChatOrGroup() {
        assertEquals("Chat", displayChatName("Mai", isGroup = false, hide = true))
        assertEquals("Group", displayChatName("Team", isGroup = true, hide = true))
    }

    @Test fun placeholderPreviewShowsNoText() {
        assertEquals("••••••", HIDDEN_PREVIEW)
    }
}
