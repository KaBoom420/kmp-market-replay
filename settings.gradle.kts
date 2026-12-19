pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // Use the verified artifacts from the GitHub releases. No private repository or token.
        listOf("binance-kmp-connector", "kmp-market-indicators", "compose-market-chart").forEach { artifact ->
            exclusiveContent {
                forRepository { maven { url = uri(".market-deps/$artifact") } }
                filter { includeModuleByRegex("io\\.github\\.kaboom420", "$artifact(-.*)?") }
            }
        }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.google\\.testing.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "kmp-market-replay"
include(":androidApp")
