plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.vanniktech.maven.publish")
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

android {
    namespace = "io.github.geofree.korusync"
    compileSdk = 36
    defaultConfig { minSdk = 23 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.work:work-testing:2.11.2")
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("korusyncReleaseSigning").orNull == "true") signAllPublications()
    coordinates("io.github.geo-free", "korusync-android", providers.gradleProperty("VERSION_NAME").get())
    pom {
        name.set("KoruSync Android")
        description.set("Experimental local-first delta cache for Android")
        url.set("https://github.com/Geo-free/korusync")
        licenses { license { name.set("Apache License, Version 2.0"); url.set("https://www.apache.org/licenses/LICENSE-2.0") } }
        developers { developer { id.set("Geo-free"); name.set("Geo-free") } }
        scm { url.set("https://github.com/Geo-free/korusync"); connection.set("scm:git:git://github.com/Geo-free/korusync.git") }
    }
}
