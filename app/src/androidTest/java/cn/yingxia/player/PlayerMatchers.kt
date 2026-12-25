package cn.yingxia.player

import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText

// The timestamp changes while playing and lands in the middle of the Chinese label.
internal fun addBookmarkButton(context: Context): SemanticsMatcher {
    val parts = context.getString(R.string.bookmark_add_at, "|").split('|').filter(String::isNotBlank)
    return parts.fold(hasClickAction()) { button, part ->
        button and hasText(part, substring = true)
    }
}
