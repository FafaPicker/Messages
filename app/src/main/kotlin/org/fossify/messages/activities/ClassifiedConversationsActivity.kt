package org.fossify.messages.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.beGoneIf
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.R
import org.fossify.messages.adapters.ClassifiedConversationsAdapter
import org.fossify.messages.databinding.ActivityRecycleBinConversationsBinding
import org.fossify.messages.extensions.conversationsDB
import org.fossify.messages.extensions.emptyClassifiedMessages
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.helpers.CATEGORY_SPAM
import org.fossify.messages.helpers.CATEGORY_USED_OTP
import org.fossify.messages.helpers.CLASSIFIED_CATEGORY
import org.fossify.messages.helpers.THREAD_ID
import org.fossify.messages.helpers.THREAD_TITLE
import org.fossify.messages.models.Conversation
import org.fossify.messages.models.Events
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

@Suppress("TooManyFunctions")
class ClassifiedConversationsActivity : SimpleActivity() {
    private var bus: EventBus? = null
    private lateinit var category: MessageCategory
    private val binding by viewBinding(ActivityRecycleBinConversationsBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        val categoryValue = intent.getStringExtra(CLASSIFIED_CATEGORY) ?: CATEGORY_SPAM
        category = if (categoryValue == CATEGORY_USED_OTP) {
            MessageCategory.USED_OTP
        } else {
            MessageCategory.SPAM
        }

        binding.recycleBinToolbar.title = getTitleForCategory()
        setupOptionsMenu()
        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.conversationsList))
        setupMaterialScrollListener(
            scrollingView = binding.conversationsList,
            topAppBar = binding.recycleBinAppbar
        )

        bus = EventBus.getDefault()
        runCatching { bus?.register(this) }
        loadConversations()
    }

    override fun onResume() {
        super.onResume()
        binding.recycleBinToolbar.title = getTitleForCategory()
        setupTopAppBar(binding.recycleBinAppbar, NavigationIcon.Arrow)
        loadConversations()
    }

    override fun onDestroy() {
        super.onDestroy()
        bus?.unregister(this)
    }

    private fun getTitleForCategory(): String = if (category == MessageCategory.SPAM) {
        getString(R.string.spam_bin)
    } else {
        getString(R.string.used_otp_messages)
    }

    private fun setupOptionsMenu() {
        binding.recycleBinToolbar.inflateMenu(R.menu.recycle_bin_menu)
        binding.recycleBinToolbar.menu.findItem(R.id.empty_recycle_bin)?.title =
            if (category == MessageCategory.SPAM) {
                getString(R.string.empty_spam_bin)
            } else {
                getString(R.string.empty_used_otp)
            }
        binding.recycleBinToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.empty_recycle_bin -> confirmEmpty()
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
    }

    private fun updateOptionsMenu(conversations: ArrayList<Conversation>) {
        binding.recycleBinToolbar.menu.findItem(R.id.empty_recycle_bin)?.isVisible = conversations.isNotEmpty()
    }

    private fun loadConversations() {
        ensureBackgroundThread {
            val conversations = runCatching {
                conversationsDB.getConversationsByCategory(category.value).toMutableList() as ArrayList<Conversation>
            }.getOrDefault(ArrayList())

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setupConversations(conversations)
            }
        }
    }

    private fun confirmEmpty() {
        val messageId = if (category == MessageCategory.SPAM) {
            R.string.empty_spam_bin_confirmation
        } else {
            R.string.empty_used_otp_confirmation
        }
        ConfirmationDialog(
            activity = this,
            message = "",
            messageId = messageId,
            positive = org.fossify.commons.R.string.yes,
            negative = org.fossify.commons.R.string.no
        ) {
            ensureBackgroundThread {
                emptyClassifiedMessages(category)
                loadConversations()
            }
        }
    }

    private fun getOrCreateAdapter(): ClassifiedConversationsAdapter {
        var currAdapter = binding.conversationsList.adapter
        if (currAdapter == null) {
            hideKeyboard()
            currAdapter = ClassifiedConversationsAdapter(
                activity = this,
                recyclerView = binding.conversationsList,
                category = category,
                onRefresh = { notifyDatasetChanged() },
                itemClick = { handleConversationClick(it) }
            )
            binding.conversationsList.adapter = currAdapter
            if (areSystemAnimationsEnabled) {
                binding.conversationsList.scheduleLayoutAnimation()
            }
        }
        return currAdapter as ClassifiedConversationsAdapter
    }

    private fun setupConversations(conversations: ArrayList<Conversation>) {
        val sorted = conversations.sortedByDescending { it.date }.toMutableList() as ArrayList<Conversation>
        showOrHidePlaceholder(sorted.isEmpty())
        updateOptionsMenu(sorted)
        runCatching {
            getOrCreateAdapter().updateConversations(sorted)
        }
    }

    private fun showOrHidePlaceholder(show: Boolean) {
        binding.conversationsFastscroller.beGoneIf(show)
        binding.noConversationsPlaceholder.beVisibleIf(show)
        binding.noConversationsPlaceholder.text = if (category == MessageCategory.SPAM) {
            getString(R.string.no_spam_messages)
        } else {
            getString(R.string.no_used_otp_messages)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun notifyDatasetChanged() {
        getOrCreateAdapter().notifyDataSetChanged()
    }

    private fun handleConversationClick(any: Any) {
        val conversation = any as Conversation
        Intent(this, ThreadActivity::class.java).apply {
            putExtra(THREAD_ID, conversation.threadId)
            putExtra(THREAD_TITLE, conversation.title)
            putExtra(CLASSIFIED_CATEGORY, category.value)
            startActivity(this)
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun refreshConversations(@Suppress("unused") event: Events.RefreshConversations) {
        loadConversations()
    }
}
