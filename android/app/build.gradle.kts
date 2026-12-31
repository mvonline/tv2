plugins {
    id("com.android.application") version "8.9.2"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}
android {
    namespace = "one.vafa.tv2"
    compileSdk = 35
    defaultConfig {
        applicationId = "one.vafa.tv2"
        minSdk = 24
        targetSdk = 35
        val revision = providers.gradleProperty("tv2Revision").get().toInt()
        versionCode = revision + 1
        versionName = "0.0.${revision}DEV"
    }
    buildTypes {
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("androidx.media3:media3-session:1.6.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
}

// Package the same station and path rules that the web client imports.
val topicAssets = tasks.register<Sync>("topicAssets") {
    from("../../backend/topic_rules.json")
    from("../../backend/data/channels.json")
    from("../../backend/data/ispane_catalog.json")
    // Only ship artwork referenced by the bundled directory, not the entire logo archive.
    val seed = file("../../backend/data/channels.json")
    val rows = (groovy.json.JsonSlurper().parseText(seed.readText()) as Map<*, *>)["channels"] as List<*>
    val paths = rows.mapNotNull { (it as Map<*, *>)["logo"] as? String }
        .filter { it.startsWith("logo/") }.map { it.removePrefix("logo/") }
    from("../../logo") {
        into("logo")
        include(paths)
    }
    into(layout.buildDirectory.dir("generated/topicAssets"))
    val converter = file("../thumbnail_logos.py")
    val python = providers.gradleProperty("logoPython").orElse("/usr/bin/python3").get()
    inputs.file(converter)
    inputs.property("logoPython", python)
    doLast {
        if (File(python).canExecute()) {
            val result = ProcessBuilder(python, converter.absolutePath, destinationDir.resolve("logo").absolutePath)
                .inheritIO().start().waitFor()
            if (result != 0) logger.warn("Logo conversion unavailable, retaining bundled SVGs")
        }
    }
}
android.sourceSets["main"].assets.srcDir(topicAssets)
tasks.named("preBuild") { dependsOn(topicAssets) }
