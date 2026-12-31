package com.samosa.player.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.samosa.player.R
import com.samosa.player.databinding.ItemActionSheetBinding
import com.samosa.player.databinding.ViewActionSheetBinding

/**
 * Minimal bottom sheet listing a set of actions (icon + label).
 * Every action maps to an existing feature of the screen that opens it.
 */
class ActionSheet : BottomSheetDialogFragment() {

    data class Action(
        @DrawableRes val icon: Int,
        val title: String,
        val subtitle: String? = null,
        val destructive: Boolean = false,
        val selected: Boolean = false,
        val onClick: () -> Unit
    )

    companion object {
        private const val ARG_TITLE = "title"

        fun show(manager: FragmentManager, title: String?, actions: List<Action>) {
            if (actions.isEmpty()) return
            if (manager.isStateSaved) return
            val sheet = ActionSheet().apply {
                arguments = Bundle().apply { putString(ARG_TITLE, title) }
                this.actions = actions
            }
            sheet.show(manager, "action_sheet")
        }
    }

    private var actions: List<Action> = emptyList()
    private var binding: ViewActionSheetBinding? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (actions.isEmpty()) dismissAllowingStateLoss()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val b = ViewActionSheetBinding.inflate(inflater, container, false)
        binding = b
        val title = arguments?.getString(ARG_TITLE)
        if (title.isNullOrBlank()) {
            b.sheetTitle.visibility = View.GONE
        } else {
            b.sheetTitle.text = title
            b.sheetTitle.visibility = View.VISIBLE
        }
        b.sheetRecycler.layoutManager = LinearLayoutManager(requireContext())
        b.sheetRecycler.adapter = Adapter(actions)
        return b.root
    }

    override fun onDestroyView() {
        binding?.sheetRecycler?.adapter = null
        binding = null
        super.onDestroyView()
    }

    private inner class Adapter(private val items: List<Action>) :
        RecyclerView.Adapter<Adapter.Holder>() {

        inner class Holder(val itemBinding: ItemActionSheetBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemActionSheetBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val action = items[position]
            val b = holder.itemBinding
            val ctx = b.root.context
            b.actionIcon.setImageResource(action.icon)
            b.actionIcon.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    ctx,
                    if (action.destructive) R.color.color_error else R.color.color_on_surface_variant
                )
            )
            b.actionTitle.text = action.title
            b.actionTitle.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (action.destructive) R.color.color_error else R.color.color_on_surface
                )
            )
            if (action.subtitle.isNullOrEmpty()) {
                b.actionSubtitle.visibility = View.GONE
            } else {
                b.actionSubtitle.text = action.subtitle
                b.actionSubtitle.visibility = View.VISIBLE
            }
            b.actionCheck.visibility = if (action.selected) View.VISIBLE else View.INVISIBLE
            b.root.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val selected = items[pos]
                dismissAllowingStateLoss()
                selected.onClick()
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
