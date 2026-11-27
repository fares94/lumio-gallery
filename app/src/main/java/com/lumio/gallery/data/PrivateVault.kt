package com.lumio.gallery.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.*
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class VaultEntry(val id: String, val name: String, val mime: String)
class PrivateVault(private val context: Context) {
    private val dir = File(context.noBackupFilesDir,"private_vault").apply { mkdirs() }
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("lumio_private_v1",null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("lumio_private_v1",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(300,KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL).build())
        }.generateKey()
    }
    private fun encrypt(file:File, write:(OutputStream)->Unit) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE,key()) }
        file.outputStream().use { out -> out.write(cipher.iv.size);out.write(cipher.iv);CipherOutputStream(out,cipher).use(write) }
    }
    private fun open(file:File):InputStream {
        val input=file.inputStream();try { val size=input.read();require(size==12);val iv=ByteArray(size);DataInputStream(input).readFully(iv);val c=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,iv))};return CipherInputStream(input,c) }catch(e:Exception){input.close();throw e}
    }
    fun add(item:MediaItem):VaultEntry {
        val id=UUID.randomUUID().toString();val data=File(dir,"$id.data");val meta=File(dir,"$id.meta");val entry=VaultEntry(id,item.name,item.mime)
        try {
            require(item.size <= 100L*1024*1024) { "Private media must be smaller than 100 MB" }
            val original=MessageDigest.getInstance("SHA-256")
            encrypt(data){out->context.contentResolver.openInputStream(item.uri)?.use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;original.update(b,0,n);out.write(b,0,n)}}?:error("Cannot open photo")}
            val verified=MessageDigest.getInstance("SHA-256");open(data).use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;verified.update(b,0,n)}};check(original.digest().contentEquals(verified.digest())){"Encrypted copy verification failed"}
            encrypt(meta){out->DataOutputStream(out).apply{writeUTF(entry.name);writeUTF(entry.mime);flush()}};return entry
        }
        catch(e:Exception){data.delete();meta.delete();throw e}
    }
    fun list():List<VaultEntry> = dir.listFiles().orEmpty().filter{it.extension=="meta"}.map { f -> open(f).use{input->DataInputStream(input).let { d -> val name=d.readUTF();val mime=d.readUTF();while(d.read()!=-1){};VaultEntry(f.nameWithoutExtension,name,mime) }} }
    fun image(entry:VaultEntry):android.graphics.Bitmap? = open(File(dir,"${entry.id}.data")).use{input->android.graphics.BitmapFactory.decodeStream(input,null,android.graphics.BitmapFactory.Options().apply{inSampleSize=2})}
    fun restore(entry:VaultEntry){writeMedia(context,entry.name,entry.mime,if(entry.mime.startsWith("video/"))"Movies/Lumio" else "Pictures/Lumio"){out->open(File(dir,"${entry.id}.data")).use{it.copyTo(out)}};delete(entry)}
    fun delete(entry:VaultEntry){File(dir,"${entry.id}.meta").delete();File(dir,"${entry.id}.data").delete()}
}
