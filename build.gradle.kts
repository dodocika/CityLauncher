plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}

// This repo lives in a synced folder. Build output goes elsewhere so sync cannot lock it.
System.getenv("CARLAUNCHER_BUILD_DIR")?.let { dir ->
    allprojects { layout.buildDirectory.set(File(dir, name)) }
}
