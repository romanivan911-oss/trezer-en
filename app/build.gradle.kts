import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val externalKeystorePropsFile = file(System.getenv("AEGIS_KEYSTORE_PROPERTIES") ?: "${System.getProperty("user.home")}/.aegis/keystore.properties")
val activeKeystoreFile = when {
    externalKeystorePropsFile.exists() -> externalKeystorePropsFile
    keystorePropsFile.exists() -> keystorePropsFile
    else -> null
}
val keystoreProps = Properties().apply {
    if (activeKeystoreFile != null) {
        activeKeystoreFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "app.aegis.vault"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trezer.vault.en"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1-en"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (activeKeystoreFile != null && keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            enableUnitTestCoverage = false
            enableAndroidTestCoverage = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val relSign = signingConfigs.findByName("release")
            if (relSign != null) {
                signingConfig = relSign
            }
        }
    }

    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

dependencies {
    implementation(project(":core-crypto"))
    implementation(project(":core-vault"))
    implementation(project(":core-files"))
    implementation(project(":core-search"))
    implementation(project(":platform-vault"))
    implementation(project(":platform-keyboard"))
    implementation(project(":platform-llm"))
    implementation(project(":platform-audio"))
    implementation(project(":feature-onboarding"))
    implementation(project(":feature-unlock"))
    implementation(project(":feature-files"))
    implementation(project(":feature-editor"))

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
