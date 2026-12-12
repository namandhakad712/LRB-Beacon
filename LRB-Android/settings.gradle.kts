pluginManagement {
    repositories {
        // Aliyun mirrors first: Maven Central rate-limits (HTTP 429) shared
        // egress IPs, which fails builds spuriously. The mirrors carry
        // identical content; google()/mavenCentral()/gradlePluginPortal()
        // remain as authoritative fallbacks (harmless ordering on CI).
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        google()
        mavenCentral()
    }
}

rootProject.name = "LRB-Beacon"
include(":app")
