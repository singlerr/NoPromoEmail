package io.github.singlerr.nopromo.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TermsAutoUncheckerService : AccessibilityService() {

    companion object {
        private val OPTIONAL_KEYWORDS = listOf(
            "선택", "마케팅", "광고", "이벤트", "프로모션",
            "혜택", "알림", "푸시", "뉴스레터", "수신 동의",
            "SNS", "소셜", "할인", "쿠폰", "맞춤"
        )

        private val REQUIRED_KEYWORDS = listOf(
            "이용약관", "서비스 이용약관"
        )

        private val PROTECTED_KEYWORDS = listOf(
            "전체 동의", "모두 동의", "전체선택", "모두선택"
        )

        private val TARGET_PACKAGES: Set<String>? = null
    }

    private val serviceScope = MainScope()
    private var lastProcessedPackageName: String? = null
    private var lastProcessedTimestamp: Long = 0

    private fun AccessibilityNodeInfo.isCheckableCompat(): Boolean {
        return if (Build.VERSION_CODES.R <= Build.VERSION.SDK_INT) {
            isCheckable
        } else {
            @Suppress("DEPRECATION")
            isCheckable
        }
    }

    private fun AccessibilityNodeInfo.isCheckedCompat(): Boolean {
        return if (Build.VERSION_CODES.R <= Build.VERSION.SDK_INT) {
            isChecked
        } else {
            @Suppress("DEPRECATION")
            isChecked
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return
        }

        val packageName = event.packageName?.toString()
        if (packageName.isNullOrBlank()) return

        if (TARGET_PACKAGES != null && packageName !in TARGET_PACKAGES) {
            return
        }

        val now = System.currentTimeMillis()
        if (packageName == lastProcessedPackageName && now - lastProcessedTimestamp < 500) {
            return
        }
        lastProcessedPackageName = packageName
        lastProcessedTimestamp = now

        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val changeTypes = event.contentChangeTypes
            if (changeTypes == 0 ||
                !(changeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED != 0 ||
                  changeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0)) {
                return
            }
        }

        val rootNode = rootInActiveWindow ?: return

        serviceScope.launch {
            delay(300)
            withContext(Dispatchers.Main) {
                findAndProcessCheckboxes(rootNode)
            }
        }
    }

    override fun onInterrupt() {}

    private fun findAndProcessCheckboxes(rootNode: AccessibilityNodeInfo) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(rootNode)

        val processed = mutableSetOf<Int>()

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()

            if (node.isCheckableCompat()) {
                val nodeHash = System.identityHashCode(node)
                if (nodeHash !in processed) {
                    processed.add(nodeHash)
                    processCheckbox(node)
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { child ->
                    queue.addLast(child)
                }
            }
        }
    }

    private fun processCheckbox(node: AccessibilityNodeInfo) {
        val text = getNodeText(node)

        if (text.isNullOrBlank()) {
            return
        }

        if (isProtectedCheckbox(text)) {
            return
        }

        if (!node.isCheckedCompat()) {
            return
        }

        if (isRequiredTerm(text)) {
            return
        }

        if (isOptionalTerm(text)) {
            performClick(node)
        }
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String? {
        val textBuilder = StringBuilder()

        node.text?.let {
            textBuilder.append(it.toString().trim())
        }

        node.contentDescription?.let {
            if (textBuilder.isNotEmpty()) textBuilder.append(" ")
            textBuilder.append(it.toString().trim())
        }

        val parent = node.parent
        if (parent != null) {
            for (i in 0 until parent.childCount) {
                val sibling = parent.getChild(i)
                if (sibling != null && sibling != node) {
                    sibling.text?.let { siblingText ->
                        val trimmed = siblingText.toString().trim()
                        if (trimmed.isNotEmpty() && trimmed.length < 100) {
                            if (textBuilder.isNotEmpty()) textBuilder.append(" ")
                            textBuilder.append(trimmed)
                        }
                    }
                }
            }
        }

        val result = textBuilder.toString().trim()
        return if (result.isNotEmpty()) result else null
    }

    private fun isProtectedCheckbox(text: String): Boolean {
        val lowerText = text.lowercase()
        return PROTECTED_KEYWORDS.any { lowerText.contains(it.lowercase()) }
    }

    private fun isRequiredTerm(text: String): Boolean {
        val lowerText = text.lowercase()

        if (lowerText.contains("선택")) {
            return false
        }

        return REQUIRED_KEYWORDS.any { lowerText.contains(it.lowercase()) }
    }

    private fun isOptionalTerm(text: String): Boolean {
        val lowerText = text.lowercase()

        if (lowerText.contains("선택")) {
            return true
        }

        return OPTIONAL_KEYWORDS.any { lowerText.contains(it.lowercase()) }
    }

    private fun performClick(node: AccessibilityNodeInfo) {
        try {
            val result = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)

            if (!result) {
                performClickByCoordinates(node)
            }
        } catch (e: Exception) {
        }
    }

    private fun performClickByCoordinates(node: AccessibilityNodeInfo) {
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)

        if (rect.isEmpty) {
            return
        }

        val centerX = rect.exactCenterX()
        val centerY = rect.exactCenterY()

        val path = Path().apply {
            moveTo(centerX, centerY)
        }

        val gestureBuilder = GestureDescription.Builder()
        gestureBuilder.addStroke(GestureDescription.StrokeDescription(path, 0, 100))

        try {
            dispatchGesture(gestureBuilder.build(), null, null)
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
