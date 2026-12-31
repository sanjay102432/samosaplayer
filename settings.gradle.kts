pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // Local mirror with the FFmpeg AAR (too large to be in the Gradle cache).
        maven { url = uri("file:///D:/SAMOSA_TOOLS/offline-maven") }
        google()
        mavenCentral()
    }
}

rootProject.name = "SamosaPlayer"
include(":app")
