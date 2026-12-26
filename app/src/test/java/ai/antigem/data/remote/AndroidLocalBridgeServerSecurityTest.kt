package ai.antigem.data.remote

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

class AndroidLocalBridgeServerSecurityTest {

    @Test(expected = IOException::class)
    fun negativeContentLengthIsRejectedWithoutNegativeArraySize() {
        val raw = "POST /api/health HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: -5\r\n\r\n"
        val method = AndroidLocalBridgeServer::class.java.getDeclaredMethod(
            "readRequest",
            java.io.InputStream::class.java
        )
        method.isAccessible = true
        try {
            method.invoke(
                AndroidLocalBridgeServer.instance,
                ByteArrayInputStream(raw.toByteArray(StandardCharsets.UTF_8))
            )
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

}
