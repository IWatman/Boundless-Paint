package app.painter.drive

import com.google.android.gms.common.api.CommonStatusCodes
import org.junit.Assert.*
import org.junit.Test

class DriveAuthorizationTest {
    @Test fun registrationRejectionIsNotCancellation() {
        val error = authorizationFailure(8, "Unknown error [status=UNREGISTERED_ON_API_CONSOLE]")
        assertTrue((error as DriveAuthorizationFailure).unregistered)
        assertEquals(8, error.status)
        assertTrue(authorizationFailure(CommonStatusCodes.CANCELED, null) is DriveAuthCancelledException)
    }

    @Test fun genericErrorDoesNotExposePrivateDetailsOrAssumeBadRegistration() {
        val error = authorizationFailure(8, "account information") as DriveAuthorizationFailure
        assertFalse(error.unregistered)
        assertFalse(error.message.orEmpty().contains("account information"))
        assertEquals(8, error.status)
    }
}
