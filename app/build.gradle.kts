plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ahmedsnali022.dnsshield"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ahmedsnali022.dnsshield"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"
    }

    // The signing key never lives in the repo. CI writes it from repository secrets
    // and points DNS_KEYSTORE_PROPS at the properties file it created.
    val dnsKeystoreProps = java.util.Properties().apply {
        val envPath = System.getenv("DNS_KEYSTORE_PROPS")
        val f = if (envPath != null) java.io.File(envPath) else rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val dnsStore: java.io.File? = dnsKeystoreProps.getProperty("storeFile")?.let {
        val f = java.io.File(it)
        if (f.isAbsolute) f else rootProject.file(it)
    }

    signingConfigs {
        if (dnsStore != null && dnsStore.exists()) {
            create("release") {
                storeFile = dnsStore
                storePassword = dnsKeystoreProps.getProperty("storePassword")
                keyAlias = dnsKeystoreProps.getProperty("keyAlias")
                keyPassword = dnsKeystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (dnsStore != null && dnsStore.exists()) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
