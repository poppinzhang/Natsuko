pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    name = "bundledOcr"
                    url = uri("third_party/ocr/maven")
                    metadataSources {
                        mavenPom()
                        ignoreGradleMetadataRedirection()
                    }
                }
            }
            filter { includeModule("cz.adaptech.tesseract4android", "tesseract4android") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "Natsuko"
include(":app")
