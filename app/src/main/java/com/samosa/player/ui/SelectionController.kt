package com.samosa.player.ui

import android.view.View
import com.samosa.player.data.LocalMedia

interface SelectionController {
    fun selectedItems(): List<LocalMedia>
    fun selectAll()
    fun invertSelection()
    fun trashSelected()
    fun privateSelected()
    fun exitSelection()
    fun selectionAnchor(): View?
}
