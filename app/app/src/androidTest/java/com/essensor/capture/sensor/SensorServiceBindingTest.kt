package com.essensor.capture.sensor

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.essensor.capture.PermissionsUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The binding against the real service: bind, follow its flows, let it go. */
@RunWith(AndroidJUnit4::class)
class SensorServiceBindingTest {
    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(*PermissionsUtil.required())

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun binding(create: Boolean) = runBlocking {
        withContext(Dispatchers.Main) { SensorServiceBinding(app, scope, create) }
    }

    @Test
    fun bindFollowsTheServiceAndCloseLetsItGo() = runBlocking<Unit> {
        val binding = binding(create = true)
        withContext(Dispatchers.Main) { binding.bind() }

        val service = withTimeout(5_000) { binding.service.filterNotNull().first() }
        // The binding's flows mirror the service's own.
        val monitoring = withTimeout(5_000) { binding.monitoring.filterNotNull().first() }
        assertEquals(service.monitoring.value, monitoring)
        withTimeout(5_000) { binding.link.first { it == service.link.value } }

        // A second bind changes nothing: same service, still one connection.
        withContext(Dispatchers.Main) { binding.bind() }
        assertSame(service, binding.service.value)

        withContext(Dispatchers.Main) { binding.close() }
        assertNull(binding.service.value)
        withTimeout(5_000) { binding.monitoring.first { it == null } }
        withTimeout(5_000) { binding.link.first { it == null } }
    }

    @Test
    fun closeWithoutBindAndTwiceIsHarmless() = runBlocking<Unit> {
        val binding = binding(create = true)
        withContext(Dispatchers.Main) {
            binding.close()
            binding.bind()
            binding.close()
            binding.close()
        }
        assertNull(binding.service.value)
    }

    @Test
    fun bindAgainAfterCloseReconnects() = runBlocking<Unit> {
        val binding = binding(create = true)
        withContext(Dispatchers.Main) { binding.bind() }
        withTimeout(5_000) { binding.service.filterNotNull().first() }
        withContext(Dispatchers.Main) { binding.close() }
        withContext(Dispatchers.Main) { binding.bind() }
        withTimeout(5_000) { binding.service.filterNotNull().first() }
        withContext(Dispatchers.Main) { binding.close() }
    }
}
