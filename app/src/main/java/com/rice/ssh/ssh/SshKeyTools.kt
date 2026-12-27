package com.rice.ssh.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import java.io.ByteArrayOutputStream

/**
 * Utilities for generating, inspecting, and deriving OpenSSH SSH key pairs using JSch.
 *
 * Keys are generated in OpenSSH v1 private-key format and OpenSSH public-key format. All methods
 * are CPU-bound and may be called from a background dispatcher; callers own zeroing or forgetting
 * private key strings after use.
 */
object SshKeyTools {

    /**
     * Supported key algorithms with display label and SSH wire type.
     *
     * @property label User-facing algorithm name.
     * @property sshType OpenSSH key type identifier.
     */
    enum class KeyAlgorithm(val label: String, val sshType: String) {
        RSA("RSA", "ssh-rsa"),
        ED25519("ED25519", "ssh-ed25519"),
    }

    /**
     * Result of generating a new SSH key pair.
     *
     * @property algorithm Algorithm used for generation.
     * @property privateKeyOpenSsh OpenSSH v1 private key text, optionally passphrase-encrypted.
     * @property publicKeyOpenSsh OpenSSH public key line.
     * @property fingerprint OpenSSH SHA256 fingerprint of the public key.
     * @property bits Effective key size in bits.
     */
    data class GeneratedKey(
        val algorithm: KeyAlgorithm,
        val privateKeyOpenSsh: String,
        val publicKeyOpenSsh: String,
        val fingerprint: String,
        val bits: Int,
    )

    /**
     * Metadata derived from an imported private key.
     *
     * @property algorithm SSH key algorithm name.
     * @property bits Effective key size in bits.
     * @property fingerprint OpenSSH SHA256 fingerprint.
     * @property encrypted Whether the private key is passphrase-protected.
     */
    data class KeyInfo(
        val algorithm: String,
        val bits: Int,
        val fingerprint: String,
        val encrypted: Boolean,
    )



    /**
     * Generates a new OpenSSH key pair.
     *
     * @param algorithm Key algorithm to generate.
     * @param bits RSA key size in bits; ignored for Ed25519.
     * @param passphrase Optional non-empty passphrase for private-key encryption.
     * @param comment Comment embedded in the OpenSSH public key line.
     * @return Generated private key, public key, fingerprint, and effective size.
     */
    fun generate(
        algorithm: KeyAlgorithm,
        bits: Int = 2048,
        passphrase: String? = null,
        comment: String = "ricessh",
    ): GeneratedKey {
        val jsch = JSch()
        val type = when (algorithm) {
            KeyAlgorithm.RSA -> KeyPair.RSA
            KeyAlgorithm.ED25519 -> KeyPair.ED25519
        }
        val size = if (algorithm == KeyAlgorithm.RSA) bits else 0
        val kp = if (size > 0) KeyPair.genKeyPair(jsch, type, size) else KeyPair.genKeyPair(jsch, type)
        try {
            val prv = ByteArrayOutputStream()
            val pass = passphrase?.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
            kp.writeOpenSSHv1PrivateKey(prv, pass)
            val pub = ByteArrayOutputStream()
            kp.writePublicKey(pub, comment)
            val fingerprint = SshTransport.fingerprint(kp.publicKeyBlob)
            return GeneratedKey(
                algorithm = algorithm,
                privateKeyOpenSsh = prv.toString(Charsets.UTF_8.name()),
                publicKeyOpenSsh = pub.toString(Charsets.UTF_8.name()).trim(),
                fingerprint = fingerprint,
                bits = if (algorithm == KeyAlgorithm.ED25519) 256 else kp.keySize,
            )
        } finally {
            kp.dispose()
        }
    }


    /**
     * Validates a private key, decrypts it when needed, and derives public metadata.
     *
     * Supports OpenSSH, PEM, and PuTTY PPK private-key formats accepted by JSch.
     *
     * @param privateKey Private-key text to inspect.
     * @param passphrase Passphrase for an encrypted key, or null when unencrypted.
     * @return Key metadata paired with the derived OpenSSH public key line.
     * @throws IllegalArgumentException When the key is encrypted and the passphrase is missing or wrong.
     */
    fun inspect(privateKey: String, passphrase: String?): Pair<KeyInfo, String> {
        val jsch = JSch()
        val kp = KeyPair.load(jsch, privateKey.trim().toByteArray(Charsets.UTF_8), null)
        try {
            val encrypted = kp.isEncrypted
            if (encrypted) {
                if (passphrase.isNullOrEmpty() || !kp.decrypt(passphrase.toByteArray(Charsets.UTF_8))) {
                    throw IllegalArgumentException("Invalid passphrase for private key")
                }
            }
            val pub = ByteArrayOutputStream()
            kp.writePublicKey(pub, "ricessh")
            val info = KeyInfo(
                algorithm = kp.keyTypeString,
                bits = if (kp.keyType == KeyPair.ED25519) 256 else kp.keySize,
                fingerprint = SshTransport.fingerprint(kp.publicKeyBlob),
                encrypted = encrypted,
            )
            return info to pub.toString(Charsets.UTF_8.name()).trim()
        } finally {
            kp.dispose()
        }
    }


    /** Derives the OpenSSH public key line, returning null for invalid input or a wrong passphrase. */
    fun publicKeyOf(privateKey: String, passphrase: String?): String? {
        return try {
            inspect(privateKey, passphrase).second
        } catch (e: Throwable) {
            null
        }
    }
}
