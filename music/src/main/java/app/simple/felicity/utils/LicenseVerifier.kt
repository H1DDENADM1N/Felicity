package app.simple.felicity.utils

import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Verifies a signed purchase payload against a base64-encoded RSA public key.
 *
 * Why this lives in `main` and not next to [app.simple.felicity.utils.Security] in `src/play`:
 * the only unit-test task this project runs is `testFossDebugUnitTest`, so anything that exists
 * solely in the `play` source set is never compiled into a test run and can never be covered.
 * Keeping the verifier flavour-agnostic is what makes it testable at all.
 *
 * Every failure mode returns `false` instead of throwing. A malformed key or a garbage signature
 * means "not verified", never "crash the caller" - fail-closed is the only safe direction for a
 * licence check.
 */
object LicenseVerifier {

    private const val KEY_FACTORY_ALGORITHM = "RSA"
    private const val SIGNATURE_ALGORITHM = "SHA1withRSA"

    /**
     * Returns true only when [signature] is a valid signature of [signedData] under
     * [base64PublicKey].
     */
    fun verify(base64PublicKey: String, signedData: String, signature: String): Boolean {
        if (base64PublicKey.isBlank() || signedData.isEmpty() || signature.isBlank()) {
            return false
        }
        val key = decodePublicKey(base64PublicKey) ?: return false
        val signatureBytes = decodeBase64(signature) ?: return false
        return try {
            val verifier = Signature.getInstance(SIGNATURE_ALGORITHM)
            verifier.initVerify(key)
            verifier.update(signedData.toByteArray(Charsets.UTF_8))
            verifier.verify(signatureBytes)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Decodes an X.509 RSA public key, tolerating PEM line wrapping. Returns null for anything that
     * is not a usable key rather than propagating [java.security.spec.InvalidKeySpecException].
     */
    fun decodePublicKey(base64PublicKey: String): PublicKey? {
        val encoded = decodeBase64(base64PublicKey) ?: return null
        return try {
            KeyFactory.getInstance(KEY_FACTORY_ALGORITHM)
                .generatePublic(X509EncodedKeySpec(encoded))
        } catch (e: Exception) {
            null
        }
    }

    private fun decodeBase64(value: String): ByteArray? {
        return try {
            // Keys copied out of a PEM file carry newlines and indentation; strip them so the
            // strict decoder accepts what the platform Base64 helper used to tolerate.
            Base64.getDecoder().decode(value.filterNot { it.isWhitespace() })
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
