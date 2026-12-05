package app.simple.felicity.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/**
 * Pins the licence check's contract: a good signature verifies, every bad input returns false, and
 * nothing throws. The last part is the one that matters - a verifier that crashes on a malformed
 * key turns "not purchased" into a crash in the purchase flow.
 *
 * Keys are generated per test run so the test owns its fixture and does not depend on the PEM in
 * the repository root (which is not tracked).
 */
class LicenseVerifierTest {

    private val keyPair: KeyPair = newKeyPair()
    private val otherKeyPair: KeyPair = newKeyPair()

    private val payload =
        """{"orderId":"GPA.0000-0000-0000-00000","productId":"felicity_pro","purchaseState":0}"""

    @Test
    fun `a signature from the matching key verifies`() {
        assertTrue(
            LicenseVerifier.verify(
                publicKeyBase64(keyPair),
                payload,
                sign(payload, keyPair)
            )
        )
    }

    @Test
    fun `a tampered payload does not verify`() {
        val signature = sign(payload, keyPair)

        assertFalse(
            "changing the payload must invalidate the signature",
            LicenseVerifier.verify(publicKeyBase64(keyPair), payload.replace("0", "1"), signature)
        )
    }

    @Test
    fun `a signature from a different key does not verify`() {
        assertFalse(
            LicenseVerifier.verify(
                publicKeyBase64(keyPair),
                payload,
                sign(payload, otherKeyPair)
            )
        )
    }

    @Test
    fun `a public key that is not base64 returns false instead of throwing`() {
        assertFalse(LicenseVerifier.verify("not-base64!!", payload, sign(payload, keyPair)))
    }

    @Test
    fun `a public key that is base64 but not an RSA key returns false instead of throwing`() {
        val garbage = Base64.getEncoder().encodeToString("this is not an X.509 key".toByteArray())

        assertFalse(LicenseVerifier.verify(garbage, payload, sign(payload, keyPair)))
    }

    @Test
    fun `a signature that is not base64 returns false instead of throwing`() {
        assertFalse(LicenseVerifier.verify(publicKeyBase64(keyPair), payload, "%%%not-base64%%%"))
    }

    @Test
    fun `blank or empty inputs are rejected`() {
        val signature = sign(payload, keyPair)

        assertFalse(LicenseVerifier.verify("", payload, signature))
        assertFalse(LicenseVerifier.verify("   ", payload, signature))
        assertFalse(LicenseVerifier.verify(publicKeyBase64(keyPair), "", signature))
        assertFalse(LicenseVerifier.verify(publicKeyBase64(keyPair), payload, ""))
        assertFalse(LicenseVerifier.verify(publicKeyBase64(keyPair), payload, "  "))
    }

    @Test
    fun `a PEM wrapped key with line breaks still verifies`() {
        val wrapped = publicKeyBase64(keyPair).chunked(64).joinToString("\n")

        assertTrue(
            "keys pasted from a PEM file carry newlines and must still decode",
            LicenseVerifier.verify(wrapped, payload, sign(payload, keyPair))
        )
    }

    @Test
    fun `decodePublicKey exposes the key for a valid input and null otherwise`() {
        assertNotNull(LicenseVerifier.decodePublicKey(publicKeyBase64(keyPair)))
        assertNull(LicenseVerifier.decodePublicKey("not-base64!!"))
    }

    private fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun publicKeyBase64(key: KeyPair): String =
        Base64.getEncoder().encodeToString(key.public.encoded)

    private fun sign(data: String, key: KeyPair): String {
        val signer = Signature.getInstance("SHA1withRSA")
        signer.initSign(key.private)
        signer.update(data.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(signer.sign())
    }
}
