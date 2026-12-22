plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "br.tvindoor.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "br.tvindoor.app"
        minSdk = 23
        targetSdk = 34
        val bn = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 0
        versionCode = if (bn > 0) bn else 1
        versionName = "1.$bn"
    }
    val ksPath = System.getenv("KEYSTORE_PATH")
    val ksPass = System.getenv("KEYSTORE_PASSWORD")
    val ksAlias = System.getenv("KEY_ALIAS")
    val assinar = !ksPath.isNullOrEmpty() && !ksPass.isNullOrEmpty() && !ksAlias.isNullOrEmpty() && file(ksPath).exists()
    if (assinar) {
        signingConfigs {
            create("fixa") {
                storeFile = file(ksPath!!)
                storeType = "pkcs12"
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksPass
            }
        }
        buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("fixa") } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("org.nanohttpd:nanohttpd:2.3.1")
}
