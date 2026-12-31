import java.net.HttpURLConnection
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.myintplus"
    compileSdk = 36

    val envVersionCode = System.getenv("VERSION_CODE")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    val envVersionName = System.getenv("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }

    val envKeystorePath = System.getenv("KEYSTORE_PATH")?.trim().orEmpty()
    val envKeystorePassword = System.getenv("KEYSTORE_PASSWORD").orEmpty()
    val envKeyAlias = System.getenv("KEY_ALIAS")?.trim().orEmpty()
    val envKeyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val hasPinnedKeystore = envKeystorePath.isNotEmpty() &&
        envKeystorePassword.isNotEmpty() &&
        envKeyAlias.isNotEmpty() &&
        envKeyPassword.isNotEmpty() &&
        file(envKeystorePath).isFile
    val localDebugKeystore = file("${rootDir}/debug.keystore")

    defaultConfig {
        applicationId = "com.myintplus"
        minSdk = 24
        targetSdk = 36
        versionCode = envVersionCode ?: 254
        versionName = envVersionName ?: "2.5.4"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasPinnedKeystore) {
            create("pinned") {
                storeFile = file(envKeystorePath)
                storePassword = envKeystorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        } else {
            getByName("debug") {
                if (localDebugKeystore.isFile) {
                    storeFile = localDebugKeystore
                    storePassword = "android"
                    keyAlias = "androiddebugkey"
                    keyPassword = "android"
                }
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = if (hasPinnedKeystore) {
                signingConfigs.getByName("pinned")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            if (hasPinnedKeystore) {
                signingConfig = signingConfigs.getByName("pinned")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
        compose = true
    }

    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("tr", "en")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            it.systemProperty("junit.platform.discovery.issue.severity.critical", "WARNING")
        }
    }
}

val downloadLibv2rayAar by tasks.registering {
    val aarFile = layout.projectDirectory.file("libs/libv2ray.aar").asFile
    val minBytes = 1_048_576L // 1 MB
    val sourceUrl = "https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.12.22/libv2ray.aar"

    outputs.upToDateWhen {
        aarFile.exists() && aarFile.length() >= minBytes
    }

    doLast {
        if (aarFile.exists() && aarFile.length() >= minBytes) {
            logger.lifecycle("libv2ray.aar already present (${aarFile.length()} bytes), skipping download.")
            return@doLast
        }

        aarFile.parentFile?.mkdirs()
        val tmpFile = file("${aarFile.absolutePath}.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        logger.lifecycle("Downloading libv2ray.aar from $sourceUrl ...")
        try {
            var currentUrl = URI.create(sourceUrl).toURL()
            var connection: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 8) {
                val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    setRequestProperty("User-Agent", "MyintPlus-Gradle-Build")
                }
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")
                        ?: throw GradleException("Redirect ($code) without Location header while downloading libv2ray.aar")
                    conn.disconnect()
                    currentUrl = currentUrl.toURI().resolve(location).toURL()
                    redirects++
                } else if (code in 200..299) {
                    connection = conn
                    break
                } else {
                    conn.disconnect()
                    throw GradleException(
                        "Failed to download libv2ray.aar: HTTP $code from $currentUrl. " +
                            "Check internet connectivity or manually place a valid libv2ray.aar (>= 1 MB) at ${aarFile.absolutePath}."
                    )
                }
            }

            val activeConn = connection
                ?: throw GradleException("Too many redirects while downloading libv2ray.aar from $sourceUrl")

            try {
                activeConn.inputStream.use { input ->
                    tmpFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            } finally {
                activeConn.disconnect()
            }

            if (!tmpFile.exists() || tmpFile.length() < minBytes) {
                val actualSize = tmpFile.length()
                tmpFile.delete()
                throw org.gradle.api.GradleException(
                    "Downloaded libv2ray.aar is invalid or smaller than 1 MB ($actualSize bytes). " +
                        "Check network access or place a valid libv2ray.aar at ${aarFile.absolutePath}."
                )
            }

            val header = ByteArray(2)
            val headerRead = tmpFile.inputStream().use { it.read(header) }
            if (headerRead != 2 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                tmpFile.delete()
                throw org.gradle.api.GradleException(
                    "Downloaded libv2ray.aar is not a valid AAR/ZIP archive. " +
                        "Please verify $sourceUrl or place a valid libv2ray.aar at ${aarFile.absolutePath}."
                )
            }

            if (aarFile.exists()) aarFile.delete()
            if (!tmpFile.renameTo(aarFile)) {
                tmpFile.copyTo(aarFile, overwrite = true)
                tmpFile.delete()
            }
            logger.lifecycle("Downloaded libv2ray.aar successfully (${aarFile.length()} bytes).")
        } catch (e: org.gradle.api.GradleException) {
            tmpFile.delete()
            throw e
        } catch (e: Exception) {
            tmpFile.delete()
            throw org.gradle.api.GradleException(
                "Unable to download libv2ray.aar from $sourceUrl (${e.javaClass.simpleName}: ${e.message}). " +
                    "Ensure internet access is available or place libv2ray.aar (>= 1 MB) at ${aarFile.absolutePath}.",
                e
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(downloadLibv2rayAar)
}

dependencies {
    // Core native Xray AAR library (auto-downloaded before preBuild if missing or < 1 MB)
    implementation(files("libs/libv2ray.aar"))

    // AndroidX Core Libraries
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)

    // Compose Libraries
    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)

    debugImplementation(libs.androidx.compose.ui.tooling)

    // Data and Storage Libraries
    implementation(libs.mmkv.static)
    implementation(libs.gson)
    implementation(libs.okhttp)

    // Reactive and Utility Libraries
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // QR Code: CameraX + ZXing
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.compose)
    implementation(libs.core)

    // AndroidX Lifecycle and Architecture Components
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)

    // Background Task Libraries
    implementation(libs.work.runtime.ktx)
    implementation(libs.work.multiprocess)

    // Reorderable list
    implementation(libs.reorderable)

    // Testing Libraries
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
}
