import java.util.Properties

plugins {
    id("java-library")
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    val sdkDir = providers.gradleProperty("sdk.dir").orNull
        ?: System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: run {
            val localProps = rootProject.file("local.properties")
            if (localProps.exists()) {
                Properties().apply {
                    localProps.inputStream().use { load(it) }
                }.getProperty("sdk.dir")
            } else null
        }
    if (sdkDir != null) {
        val androidJar = file("$sdkDir/platforms/android-36/android.jar")
        if (androidJar.exists()) {
            compileOnly(files(androidJar))
        }
    }
}
