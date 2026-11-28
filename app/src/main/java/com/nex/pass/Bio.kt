package com.nex.pass

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Buka dengan sidik jari/wajah: sandi master disimpan terenkripsi oleh kunci AndroidKeyStore yang butuh biometrik. */
object Bio {
    private const val ALIAS = "nexpass_bio_key"

    fun available(ctx: Context): Boolean = try {
        val bm = ctx.getSystemService(BiometricManager::class.java)
        bm != null && bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (e: Exception) {
        false
    }

    private fun newKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        return kg.generateKey()
    }

    private fun existingKey(): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        return ks.getKey(ALIAS, null) as? SecretKey
    }

    fun clear(ctx: Context) {
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        } catch (e: Exception) {
        }
        Prefs.raw(ctx).edit().remove("bio_iv").remove("bio_ct").apply()
        Prefs.bioEnabled = false
        Prefs.save(ctx)
    }

    private fun prompt(act: Activity, title: String, cipher: Cipher, onOk: (Cipher) -> Unit, onErr: (String) -> Unit) {
        val exec = act.mainExecutor
        val p = BiometricPrompt.Builder(act)
            .setTitle(title)
            .setNegativeButton("Batal", exec) { _, _ -> onErr("") }
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        p.authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), exec, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c != null) onOk(c) else onErr("Biometrik gagal.")
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                onErr(errString?.toString() ?: "")
            }
        })
    }

    /** Simpan sandi master (terenkripsi) setelah pengguna memindai biometrik. */
    fun enroll(act: Activity, masterPass: String, onDone: (Boolean, String) -> Unit) {
        try {
            val key = newKey()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            prompt(act, "Aktifkan buka dengan biometrik", c, { cipher ->
                try {
                    val ct = cipher.doFinal(masterPass.toByteArray(Charsets.UTF_8))
                    Prefs.raw(act).edit()
                        .putString("bio_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                        .putString("bio_ct", Base64.encodeToString(ct, Base64.NO_WRAP)).apply()
                    Prefs.bioEnabled = true
                    Prefs.save(act)
                    onDone(true, "")
                } catch (e: Exception) {
                    clear(act)
                    onDone(false, e.message ?: "gagal")
                }
            }, { msg ->
                clear(act)
                onDone(false, msg)
            })
        } catch (e: Exception) {
            clear(act)
            onDone(false, e.message ?: "gagal")
        }
    }

    /** Ambil sandi master setelah biometrik berhasil. */
    fun unlock(act: Activity, onPass: (String) -> Unit, onErr: (String) -> Unit) {
        try {
            val p = Prefs.raw(act)
            val iv = Base64.decode(p.getString("bio_iv", "") ?: "", Base64.NO_WRAP)
            val ct = Base64.decode(p.getString("bio_ct", "") ?: "", Base64.NO_WRAP)
            val key = existingKey()
            if (key == null || iv.isEmpty() || ct.isEmpty()) {
                clear(act)
                onErr("Biometrik perlu diaktifkan ulang.")
                return
            }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            prompt(act, "Buka Nex Pass Vault", c, { cipher ->
                try {
                    val plain = cipher.doFinal(ct)
                    val s = String(plain, Charsets.UTF_8)
                    plain.fill(0)
                    onPass(s)
                } catch (e: Exception) {
                    onErr("Biometrik gagal.")
                }
            }, { msg -> onErr(msg) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            clear(act)
            onErr("Biometrik berubah. Aktifkan ulang di menu.")
        } catch (e: Exception) {
            clear(act)
            onErr("Biometrik perlu diaktifkan ulang.")
        }
    }
}
