package io.github.johnnycube.pock8s.app.platform

import android.content.Context
import io.github.johnnycube.pock8s.data.db.LazySqlDriver
import io.github.johnnycube.pock8s.data.db.Pock8sDatabase
import io.github.johnnycube.pock8s.data.db.SqlCipherDatabases
import io.github.johnnycube.pock8s.data.vault.DatabaseKeyStore
import io.github.johnnycube.pock8s.data.vault.KeystoreWrappingKey
import io.github.johnnycube.pock8s.data.vault.SoftwareKeyPolicy
import java.io.File

/** Where the app keeps its encrypted files. All in `noBackupFilesDir`, credential-encrypted storage, never backed up. */
object Storage {
    fun vaultFile(context: Context): File = context.noBackupFilesDir.resolve("vault/credentials.bin")

    fun databaseKeyFile(context: Context): File = context.noBackupFilesDir.resolve("database.key")

    /** Theme and lock timeout: readable before the unlock, no secret (`FileAppSettingsStore`). */
    fun appSettingsFile(context: Context): File = context.noBackupFilesDir.resolve("settings/app.properties")

    /**
     * The SQLCipher database, opened on its first statement. A new database key means any existing file was encrypted
     * with a lost key; it holds settings only, so it is deleted and starts empty (decision 0003).
     */
    fun database(context: Context): Pock8sDatabase = Pock8sDatabase(
        LazySqlDriver {
            val keys = DatabaseKeyStore(
                databaseKeyFile(context),
                KeystoreWrappingKey(
                    context,
                    KeystoreWrappingKey.DATABASE_ALIAS,
                    userAuthentication = false,
                    softwareKeys = SoftwareKeyPolicy.allowWhenDebuggable(context),
                ),
            )
            val result = keys.obtain()
            if (result is DatabaseKeyStore.Result.Created) SqlCipherDatabases.delete(context)
            try {
                SqlCipherDatabases.open(context, result.key)
            } finally {
                result.key.fill(0)
            }
        },
    )
}
