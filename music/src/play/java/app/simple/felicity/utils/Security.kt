package app.simple.felicity.utils

/**
 * Play-flavour entry point for purchase verification.
 *
 * The actual verification lives in [LicenseVerifier] (in `main`) so that it can be exercised by
 * `testFossDebugUnitTest`; this object stays only as the flavour-specific name callers already use.
 *
 * Note: nothing in the app calls this yet. When the Play billing flow is wired up, it must treat a
 * `false` here as "not purchased" - [LicenseVerifier] never throws, so there is no exception path
 * to handle.
 *
 * For a secure implementation, all of this code should run on a server that talks to the device.
 * If the purchase has to be verified on the phone, obfuscate this code so it cannot be replaced
 * with a stub that treats every purchase as verified.
 */
object Security {

    /**
     * @param base64PublicKey the base64-encoded public key to verify against.
     * @param signedData the signed JSON string (signed, not encrypted).
     * @param signature the signature for the data, signed with the private key.
     */
    fun verifyPurchase(base64PublicKey: String, signedData: String, signature: String): Boolean {
        return LicenseVerifier.verify(base64PublicKey, signedData, signature)
    }
}
