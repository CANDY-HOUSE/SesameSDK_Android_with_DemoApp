package co.candyhouse.app.data.auth

import android.content.Context
import android.os.Build
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import org.json.JSONObject

/**
 * Restore Credentials: a key the system carries to the user's next device with the app's backup,
 * so Biz can sign them in there without asking. Native only stores and presents the key;
 * Biz and the server own the WebAuthn exchange and the sign-in.
 */
object RestoreKey {
    private const val MIN_PLAY_SERVICES = 242200000

    fun supported(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context, MIN_PLAY_SERVICES) == ConnectionResult.SUCCESS

    class Failure(reason: String) : Exception(reason)

    suspend fun handle(context: Context, json: JSONObject): JSONObject {
        val manager = CredentialManager.create(context)
        return when (json.getString("operation")) {
            "create" -> JSONObject().put("responseJson", create(manager, context, json.getString("requestJson")))
            "get" -> JSONObject().put("responseJson", get(manager, context, json.getString("requestJson")) ?: JSONObject.NULL)
            "clear" -> {
                manager.clearCredentialState(ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL))
                JSONObject()
            }

            else -> throw Failure("Unknown restore key operation")
        }
    }

    private suspend fun create(manager: CredentialManager, context: Context, requestJson: String): String {
        val response = try {
            try {
                manager.createCredential(context, CreateRestoreCredentialRequest(requestJson))
            } catch (_: E2eeUnavailableException) {
                // No cloud backup or screen lock on this device: keep the key for device-to-device transfer only.
                manager.createCredential(context, CreateRestoreCredentialRequest(requestJson, false))
            }
        } catch (error: CreateCredentialException) {
            throw Failure("${error.type}: ${error.errorMessage}")
        }
        return (response as CreateRestoreCredentialResponse).responseJson
    }

    private suspend fun get(manager: CredentialManager, context: Context, requestJson: String): String? {
        val response = try {
            manager.getCredential(context, GetCredentialRequest(listOf(GetRestoreCredentialOption(requestJson))))
        } catch (_: NoCredentialException) {
            return null
        } catch (error: GetCredentialException) {
            throw Failure("${error.type}: ${error.errorMessage}")
        }
        return (response.credential as RestoreCredential).authenticationResponseJson
    }
}
