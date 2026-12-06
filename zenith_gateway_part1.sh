#!/usr/bin/env bash
set -e

if [ ! -f "settings.gradle.kts" ] || [ ! -d "app/src/main/java/com/zenith/assistant" ]; then
    echo "ERROR: Run this inside the root ~/ZENITH folder."
    exit 1
fi

BASE_PKG="app/src/main/java/com/zenith/assistant"
mkdir -p "$BASE_PKG/security"
mkdir -p "$BASE_PKG/ai/adapters"

echo "[Part 1/2] Updating Gradle, CI, Models, Keystore Vault, Room Migration 1->2, and ProviderRepository..."

cat << 'EOF' > "app/build.gradle.kts"
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.zenith.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zenith.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0-gateway"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val roomVersion = "2.6.1"

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
EOF

cat << 'EOF' > ".github/workflows/build.yml"
name: Build & Test ZENITH APK

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'

      - name: Setup Gradle 8.10.2
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.10.2'

      - name: Run Unit Tests
        run: gradle testDebugUnitTest --stacktrace

      - name: Build Debug APK
        run: gradle assembleDebug --stacktrace

      - name: Upload Debug APK
        uses: actions/upload-artifact@v4
        with:
          name: zenith-gateway-debug-apk
          path: app/build/outputs/apk/debug/app-debug.apk
EOF

cat << 'EOF' > "$BASE_PKG/domain/model/ProviderProfile.kt"
package com.zenith.assistant.domain.model

import java.util.UUID

enum class ConnectionMode(val displayName: String, val badgeLabel: String) {
    DIRECT_API("DIRECT AI APIs", "DIRECT API MODE"),
    CLOUDFLARE_GATEWAY("CLOUDFLARE GATEWAY", "CLOUDFLARE GATEWAY MODE")
}

enum class AuthMethod(val displayName: String, val defaultParamName: String) {
    BEARER_TOKEN("Bearer Token", "Authorization"),
    API_KEY_HEADER("API Key Header", "x-api-key"),
    QUERY_PARAMETER("Query Parameter (?key=)", "key"),
    NO_AUTH("No Auth", ""),
    CUSTOM_AUTH("Custom Auth", "Authorization")
}

enum class ConnectionStatus(val label: String) {
    UNTESTED("UNTESTED"),
    CONNECTED("CONNECTED"),
    INVALID_API_KEY("INVALID API KEY"),
    INVALID_ENDPOINT("INVALID ENDPOINT"),
    MODEL_NOT_FOUND("MODEL NOT FOUND"),
    RATE_LIMITED("RATE LIMITED"),
    NETWORK_ERROR("NETWORK ERROR"),
    UNSUPPORTED_FORMAT("UNSUPPORTED FORMAT"),
    UNKNOWN_ERROR("PROVIDER ERROR")
}

enum class ProviderProtocol {
    OPENAI_COMPATIBLE,
    GEMINI_NATIVE,
    ANTHROPIC_NATIVE,
    MOCK_OFFLINE
}

enum class ProviderType(
    val displayName: String,
    val protocol: ProviderProtocol,
    val defaultBaseUrl: String,
    val defaultEndpointPath: String,
    val defaultModel: String,
    val defaultAuthMethod: AuthMethod,
    val defaultAuthHeaderName: String
) {
    DEEPSEEK(
        displayName = "DeepSeek",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "deepseek-chat",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    OPENAI(
        displayName = "OpenAI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "gpt-4o-mini",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    GOOGLE_GEMINI(
        displayName = "Google Gemini",
        protocol = ProviderProtocol.GEMINI_NATIVE,
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultEndpointPath = "/models/{model}:generateContent",
        defaultModel = "gemini-2.5-flash",
        defaultAuthMethod = AuthMethod.API_KEY_HEADER,
        defaultAuthHeaderName = "x-goog-api-key"
    ),
    ANTHROPIC_CLAUDE(
        displayName = "Anthropic Claude",
        protocol = ProviderProtocol.ANTHROPIC_NATIVE,
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultEndpointPath = "/messages",
        defaultModel = "claude-sonnet-4-5",
        defaultAuthMethod = AuthMethod.API_KEY_HEADER,
        defaultAuthHeaderName = "x-api-key"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "deepseek/deepseek-chat",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    GROQ(
        displayName = "Groq",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "llama-3.3-70b-versatile",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    TOGETHER_AI(
        displayName = "Together AI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.together.xyz/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    MISTRAL_AI(
        displayName = "Mistral AI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "mistral-small-latest",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    CEREBRAS(
        displayName = "Cerebras",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "llama-3.3-70b",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    XAI(
        displayName = "xAI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "grok-3-mini",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.example.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    CUSTOM(
        displayName = "Custom Provider",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    MOCK(
        displayName = "Mock / Offline",
        protocol = ProviderProtocol.MOCK_OFFLINE,
        defaultBaseUrl = "local://mock",
        defaultEndpointPath = "",
        defaultModel = "mock-offline",
        defaultAuthMethod = AuthMethod.NO_AUTH,
        defaultAuthHeaderName = ""
    )
}

data class ProviderProfile(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val providerType: ProviderType,
    val connectionMode: ConnectionMode = ConnectionMode.DIRECT_API,
    val baseUrl: String,
    val endpointPath: String,
    val modelName: String,
    val authMethod: AuthMethod = providerType.defaultAuthMethod,
    val authHeaderOrParamName: String = providerType.defaultAuthHeaderName,
    val customHeadersJson: String = "{}",
    val customConfigJson: String = "{\"temperature\":0.65,\"max_tokens\":1024}",
    val connectionStatus: ConnectionStatus = ConnectionStatus.UNTESTED,
    val lastStatusDetail: String? = null,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val fallbackPriority: Int = 0, // 0 = not in fallback chain; 1+ = fallback order
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
EOF

cat << 'EOF' > "$BASE_PKG/domain/model/AppSettings.kt"
package com.zenith.assistant.domain.model

enum class VoiceLanguage(val label: String, val localeTag: String) {
    ENGLISH_US("English (US)", "en-US"),
    HINDI_IN("Hindi (India)", "hi-IN"),
    URDU_PK("Urdu (Pakistan)", "ur-PK")
}

enum class ZenithThemeStyle(val displayName: String) {
    NEON_CYAN("Neon Cyan"),
    ELECTRIC_BLUE("Electric Blue"),
    QUANTUM_PURPLE("Quantum Purple")
}

data class AppSettings(
    val activeProviderId: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.DIRECT_API,
    val fallbackEnabled: Boolean = false,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH_US,
    val ttsSpeechRate: Float = 1.0f,
    val themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN
)
EOF

cat << 'EOF' > "$BASE_PKG/security/ApiKeyVault.kt"
package com.zenith.assistant.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface ApiKeyStore {
    fun saveKey(profileId: String, apiKey: String)
    fun getKey(profileId: String): String?
    fun deleteKey(profileId: String)
    fun hasKey(profileId: String): Boolean
    fun getMaskedKey(profileId: String): String
}

/**
 * Encrypts per-profile API keys using an Android Keystore AES-256-GCM key and stores only
 * Base64(iv + ciphertext) in a private SharedPreferences file, completely separate from Room.
 */
class AndroidKeystoreApiKeyVault(context: Context) : ApiKeyStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveKey(profileId: String, apiKey: String) {
        val cleaned = apiKey.trim()
        if (cleaned.isEmpty()) return
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)

        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        prefs.edit().putString(keyFor(profileId), encoded).apply()
    }

    override fun getKey(profileId: String): String? {
        val encoded = prefs.getString(keyFor(profileId), null) ?: return null
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val encrypted = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun deleteKey(profileId: String) {
        prefs.edit().remove(keyFor(profileId)).apply()
    }

    override fun hasKey(profileId: String): Boolean = prefs.contains(keyFor(profileId))

    override fun getMaskedKey(profileId: String): String {
        val key = getKey(profileId)?.trim().orEmpty()
        return maskSecret(key)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun keyFor(profileId: String): String = "enc_key_$profileId"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ZenithApiKeyVaultMasterKey"
        private const val PREFS_NAME = "zenith_encrypted_api_keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun maskSecret(secret: String): String {
            val trimmed = secret.trim()
            if (trimmed.isEmpty()) return "None"
            if (trimmed.length <= 6) return "••••••••"
            val prefix = trimmed.take(4)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/data/local/ProviderProfileEntity.kt"
package com.zenith.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType

@Entity(
    tableName = "provider_profiles",
    indices = [Index(value = ["updatedAt"])]
)
data class ProviderProfileEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val providerType: ProviderType,
    val connectionMode: ConnectionMode,
    val baseUrl: String,
    val endpointPath: String,
    val modelName: String,
    val authMethod: AuthMethod,
    val authHeaderOrParamName: String,
    val customHeadersJson: String,
    val customConfigJson: String,
    val connectionStatus: ConnectionStatus,
    val lastStatusDetail: String?,
    val enabled: Boolean,
    val isDefault: Boolean,
    val fallbackPriority: Int,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain(): ProviderProfile = ProviderProfile(
        id = id,
        displayName = displayName,
        providerType = providerType,
        connectionMode = connectionMode,
        baseUrl = baseUrl,
        endpointPath = endpointPath,
        modelName = modelName,
        authMethod = authMethod,
        authHeaderOrParamName = authHeaderOrParamName,
        customHeadersJson = customHeadersJson,
        customConfigJson = customConfigJson,
        connectionStatus = connectionStatus,
        lastStatusDetail = lastStatusDetail,
        enabled = enabled,
        isDefault = isDefault,
        fallbackPriority = fallbackPriority,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(profile: ProviderProfile): ProviderProfileEntity = ProviderProfileEntity(
            id = profile.id,
            displayName = profile.displayName.trim(),
            providerType = profile.providerType,
            connectionMode = profile.connectionMode,
            baseUrl = profile.baseUrl.trim(),
            endpointPath = profile.endpointPath.trim(),
            modelName = profile.modelName.trim(),
            authMethod = profile.authMethod,
            authHeaderOrParamName = profile.authHeaderOrParamName.trim(),
            customHeadersJson = profile.customHeadersJson.trim().ifEmpty { "{}" },
            customConfigJson = profile.customConfigJson.trim().ifEmpty { "{}" },
            connectionStatus = profile.connectionStatus,
            lastStatusDetail = profile.lastStatusDetail,
            enabled = profile.enabled,
            isDefault = profile.isDefault,
            fallbackPriority = profile.fallbackPriority,
            createdAt = profile.createdAt,
            updatedAt = profile.updatedAt
        )
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/data/local/ProviderProfileDao.kt"
package com.zenith.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderProfileDao {
    @Query("SELECT * FROM provider_profiles ORDER BY isDefault DESC, updatedAt DESC")
    fun observeAllProfiles(): Flow<List<ProviderProfileEntity>>

    @Query("SELECT * FROM provider_profiles ORDER BY isDefault DESC, updatedAt DESC")
    suspend fun getAllProfiles(): List<ProviderProfileEntity>

    @Query("SELECT * FROM provider_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: String): ProviderProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: ProviderProfileEntity)

    @Query("UPDATE provider_profiles SET isDefault = 0")
    suspend fun clearDefaultFlags()

    @Query("UPDATE provider_profiles SET isDefault = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setDefaultFlag(id: String, updatedAt: Long)

    @Query("UPDATE provider_profiles SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE provider_profiles SET fallbackPriority = :priority, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setFallbackPriority(id: String, priority: Int, updatedAt: Long)

    @Query("UPDATE provider_profiles SET connectionStatus = :status, lastStatusDetail = :detail, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, detail: String?, updatedAt: Long)

    @Query("DELETE FROM provider_profiles WHERE id = :id")
    suspend fun deleteProfile(id: String)
}
EOF

cat << 'EOF' > "$BASE_PKG/data/local/ZenithConverters.kt"
package com.zenith.assistant.data.local

import androidx.room.TypeConverter
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderType

class ZenithConverters {
    @TypeConverter
    fun fromMemoryCategory(value: MemoryCategory): String = value.name

    @TypeConverter
    fun toMemoryCategory(value: String): MemoryCategory =
        runCatching { MemoryCategory.valueOf(value) }.getOrDefault(MemoryCategory.IMPORTANT_FACT)

    @TypeConverter
    fun fromMessageSender(value: MessageSender): String = value.name

    @TypeConverter
    fun toMessageSender(value: String): MessageSender =
        runCatching { MessageSender.valueOf(value) }.getOrDefault(MessageSender.AI)

    @TypeConverter
    fun fromProviderType(value: ProviderType): String = value.name

    @TypeConverter
    fun toProviderType(value: String): ProviderType =
        runCatching { ProviderType.valueOf(value) }.getOrDefault(ProviderType.OPENAI_COMPATIBLE)

    @TypeConverter
    fun fromConnectionMode(value: ConnectionMode): String = value.name

    @TypeConverter
    fun toConnectionMode(value: String): ConnectionMode =
        runCatching { ConnectionMode.valueOf(value) }.getOrDefault(ConnectionMode.DIRECT_API)

    @TypeConverter
    fun fromAuthMethod(value: AuthMethod): String = value.name

    @TypeConverter
    fun toAuthMethod(value: String): AuthMethod =
        runCatching { AuthMethod.valueOf(value) }.getOrDefault(AuthMethod.BEARER_TOKEN)

    @TypeConverter
    fun fromConnectionStatus(value: ConnectionStatus): String = value.name

    @TypeConverter
    fun toConnectionStatus(value: String): ConnectionStatus =
        runCatching { ConnectionStatus.valueOf(value) }.getOrDefault(ConnectionStatus.UNTESTED)
}
EOF

cat << 'EOF' > "$BASE_PKG/data/local/ZenithDatabase.kt"
package com.zenith.assistant.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MemoryEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        ProviderProfileEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(ZenithConverters::class)
abstract class ZenithDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun conversationDao(): ConversationDao
    abstract fun providerProfileDao(): ProviderProfileDao

    companion object {
        private const val DATABASE_NAME = "zenith_memory.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `provider_profiles` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `providerType` TEXT NOT NULL,
                        `connectionMode` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `endpointPath` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `authMethod` TEXT NOT NULL,
                        `authHeaderOrParamName` TEXT NOT NULL,
                        `customHeadersJson` TEXT NOT NULL,
                        `customConfigJson` TEXT NOT NULL,
                        `connectionStatus` TEXT NOT NULL,
                        `lastStatusDetail` TEXT,
                        `enabled` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `fallbackPriority` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_provider_profiles_updatedAt` ON `provider_profiles` (`updatedAt`)"
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        @Volatile
        private var INSTANCE: ZenithDatabase? = null

        fun getInstance(context: Context): ZenithDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ZenithDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/data/SettingsRepository.kt"
package com.zenith.assistant.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.zenithDataStore: DataStore<Preferences> by preferencesDataStore(name = "zenith_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
        val CONNECTION_MODE = stringPreferencesKey("connection_mode")
        val FALLBACK_ENABLED = booleanPreferencesKey("fallback_enabled")
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val THEME_STYLE = stringPreferencesKey("theme_style")
    }

    val settingsFlow: Flow<AppSettings> = context.zenithDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> readFromPrefs(prefs) }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.zenithDataStore.edit { prefs ->
            val current = readFromPrefs(prefs)
            val updated = transform(current)
            prefs[Keys.ACTIVE_PROVIDER_ID] = updated.activeProviderId
            prefs[Keys.CONNECTION_MODE] = updated.connectionMode.name
            prefs[Keys.FALLBACK_ENABLED] = updated.fallbackEnabled
            prefs[Keys.VOICE_LANGUAGE] = updated.voiceLanguage.name
            prefs[Keys.TTS_SPEECH_RATE] = updated.ttsSpeechRate.coerceIn(0.5f, 2.0f)
            prefs[Keys.THEME_STYLE] = updated.themeStyle.name
        }
    }

    private fun readFromPrefs(prefs: Preferences): AppSettings {
        return AppSettings(
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: "",
            connectionMode = prefs[Keys.CONNECTION_MODE]
                ?.let { runCatching { ConnectionMode.valueOf(it) }.getOrNull() }
                ?: ConnectionMode.DIRECT_API,
            fallbackEnabled = prefs[Keys.FALLBACK_ENABLED] ?: false,
            voiceLanguage = prefs[Keys.VOICE_LANGUAGE]
                ?.let { runCatching { VoiceLanguage.valueOf(it) }.getOrNull() }
                ?: VoiceLanguage.ENGLISH_US,
            ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
            themeStyle = prefs[Keys.THEME_STYLE]
                ?.let { runCatching { ZenithThemeStyle.valueOf(it) }.getOrNull() }
                ?: ZenithThemeStyle.NEON_CYAN
        )
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/data/ProviderRepository.kt"
package com.zenith.assistant.data

import com.zenith.assistant.data.local.ProviderProfileDao
import com.zenith.assistant.data.local.ProviderProfileEntity
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.security.ApiKeyStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class ProviderRepository(
    private val dao: ProviderProfileDao,
    private val keyStore: ApiKeyStore
) {
    val profilesFlow: Flow<List<ProviderProfile>> = dao.observeAllProfiles()
        .map { list -> list.map { it.toDomain() } }
        .catch { emit(emptyList()) }

    suspend fun getAllProfiles(): List<ProviderProfile> =
        dao.getAllProfiles().map { it.toDomain() }

    suspend fun getProfileById(id: String): ProviderProfile? =
        dao.getProfileById(id)?.toDomain()

    suspend fun ensureSeeded(): List<ProviderProfile> {
        val current = getAllProfiles()
        if (current.isNotEmpty()) return current

        val mockProfile = ProviderProfile(
            id = MOCK_PROFILE_ID,
            displayName = "Mock / Offline Provider",
            providerType = ProviderType.MOCK,
            connectionMode = ConnectionMode.DIRECT_API,
            baseUrl = "local://mock",
            endpointPath = "",
            modelName = "mock-offline",
            connectionStatus = ConnectionStatus.CONNECTED,
            lastStatusDetail = "Offline fallback ready",
            enabled = true,
            isDefault = true,
            fallbackPriority = 0
        )
        dao.upsertProfile(ProviderProfileEntity.fromDomain(mockProfile))
        return listOf(mockProfile)
    }

    /**
     * Saves or updates a provider profile.
     * Blank [newApiKey] preserves any existing encrypted key without overwriting it.
     * Saving a non-mock profile resets connectionStatus to UNTESTED until a real test passes.
     */
    suspend fun saveProfile(profile: ProviderProfile, newApiKey: String): ProviderProfile {
        val now = System.currentTimeMillis()
        val existing = dao.getProfileById(profile.id)?.toDomain()

        val normalized = profile.copy(
            displayName = profile.displayName.trim().ifEmpty { profile.providerType.displayName },
            baseUrl = profile.baseUrl.trim(),
            endpointPath = profile.endpointPath.trim(),
            modelName = profile.modelName.trim(),
            authHeaderOrParamName = profile.authHeaderOrParamName.trim(),
            customHeadersJson = profile.customHeadersJson.trim().ifEmpty { "{}" },
            customConfigJson = profile.customConfigJson.trim().ifEmpty { "{}" },
            connectionStatus = if (profile.providerType == ProviderType.MOCK) {
                ConnectionStatus.CONNECTED
            } else {
                ConnectionStatus.UNTESTED
            },
            lastStatusDetail = if (profile.providerType == ProviderType.MOCK) {
                "Offline fallback ready"
            } else {
                "Saved (not yet tested)"
            },
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )

        dao.upsertProfile(ProviderProfileEntity.fromDomain(normalized))

        val trimmedKey = newApiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            keyStore.saveKey(normalized.id, trimmedKey)
        }
        return normalized
    }

    suspend fun setDefaultProfile(id: String) {
        dao.clearDefaultFlags()
        dao.setDefaultFlag(id, System.currentTimeMillis())
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun toggleFallback(id: String) {
        val target = getProfileById(id) ?: return
        val newPriority = if (target.fallbackPriority > 0) {
            0
        } else {
            val maxPriority = getAllProfiles().maxOfOrNull { it.fallbackPriority } ?: 0
            maxPriority + 1
        }
        dao.setFallbackPriority(id, newPriority, System.currentTimeMillis())
    }

    suspend fun updateConnectionStatus(id: String, status: ConnectionStatus, detail: String?) {
        dao.updateStatus(id, status.name, detail, System.currentTimeMillis())
    }

    suspend fun deleteApiKey(id: String) {
        keyStore.deleteKey(id)
        dao.updateStatus(id, ConnectionStatus.UNTESTED.name, "API key deleted", System.currentTimeMillis())
    }

    suspend fun deleteProfile(id: String) {
        keyStore.deleteKey(id)
        dao.deleteProfile(id)
    }

    fun getApiKey(id: String): String? = keyStore.getKey(id)
    fun hasApiKey(id: String): Boolean = keyStore.hasKey(id)
    fun getMaskedKey(id: String): String = keyStore.getMaskedKey(id)

    companion object {
        const val MOCK_PROFILE_ID = "zenith-mock-offline"
    }
}
EOF

echo "Part 1 complete!"
