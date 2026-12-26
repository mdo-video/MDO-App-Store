package it.mdovideo.ai

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.CustomCredential
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Official Android account chooser. No WebView or password collection. */
internal object GoogleAccount {
    suspend fun token(activity:Activity,webClientId:String):String {
        require(webClientId.endsWith(".apps.googleusercontent.com"))
        val google=GetGoogleIdOption.Builder().setServerClientId(webClientId)
            .setFilterByAuthorizedAccounts(false).setAutoSelectEnabled(false).build()
        val request=GetCredentialRequest.Builder().addCredentialOption(google).build()
        val credential=CredentialManager.create(activity).getCredential(activity,request).credential
        require(credential is CustomCredential&&credential.type==GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL){"Account Google non selezionato"}
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }
}
