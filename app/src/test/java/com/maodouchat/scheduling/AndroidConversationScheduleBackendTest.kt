package com.maodouchat.scheduling

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.core.model.ScheduledMessageRequest
import com.maodouchat.data.local.dao.MessageReminderDao
import com.maodouchat.data.local.dao.ScheduledMessageDao
import com.maodouchat.data.local.entity.ScheduledMessageEntity
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidConversationScheduleBackendTest {

    private class ThreadRecorder {
        var pendingCountThread: Thread? = null
        var upsertThread: Thread? = null
        var upserted: ScheduledMessageEntity? = null
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> proxy(type: Class<T>, handler: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "toString" -> "Fake${type.simpleName}"
                "hashCode" -> System.identityHashCode(type)
                "equals" -> false
                else -> handler(method.name, args)
            }
        } as T

    private fun recordingDaos(recorder: ThreadRecorder): Pair<ScheduledMessageDao, MessageReminderDao> {
        val scheduledDao = proxy(ScheduledMessageDao::class.java) { name, args ->
            when (name) {
                "listForChatBlocking" -> {
                    recorder.pendingCountThread = Thread.currentThread()
                    emptyList<ScheduledMessageEntity>()
                }
                "upsertBlocking" -> {
                    recorder.upsertThread = Thread.currentThread()
                    recorder.upserted = args?.get(0) as ScheduledMessageEntity
                    Unit
                }
                else -> throw AssertionError("unexpected ScheduledMessageDao.$name")
            }
        }
        val reminderDao = proxy(MessageReminderDao::class.java) { name, _ ->
            throw AssertionError("unexpected MessageReminderDao.$name")
        }
        return scheduledDao to reminderDao
    }

    @Test
    fun `addScheduled writes through the io dispatcher instead of the caller thread`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recorder = ThreadRecorder()
        val (scheduledDao, reminderDao) = recordingDaos(recorder)
        val backend = AndroidConversationScheduleBackend(context, scheduledDao, reminderDao)
        val callerThread = Thread.currentThread()

        val item = backend.addScheduled(
            ownerUserId = "u1",
            request = ScheduledMessageRequest(
                chatId = "c1",
                peerUserId = "u2",
                text = "hello",
                sendAtMillis = System.currentTimeMillis() + 600_000L,
                isGroup = false,
            ),
        )

        assertNotNull("定时消息应成功入队", item)
        assertEquals("hello", recorder.upserted?.text)
        assertEquals(item?.id, recorder.upserted?.id)
        assertNotSame(
            "pendingCount 阻塞查询必须在 onDb(Dispatchers.IO) 内执行",
            callerThread,
            recorder.pendingCountThread,
        )
        assertNotSame(
            "upsertBlocking 必须统一走 onDb(Dispatchers.IO)，不得在调用线程直写 Room",
            callerThread,
            recorder.upsertThread,
        )
    }
}
