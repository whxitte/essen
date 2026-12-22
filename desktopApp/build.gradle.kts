import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // Only for the dumpIcons developer task; never shipped.
    if (hasProperty("withIconLibrary")) implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
}

if (hasProperty("withIconLibrary")) sourceSets["main"].kotlin.srcDir("src/iconDump/kotlin")

compose.desktop {
    application {
        mainClass = "app.essen.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
        // Packaging needs a JDK with jpackage; -PpackagingJdk=/path/to/jdk overrides the Gradle JDK (e.g. Android Studio's JBR has none).
        (findProperty("packagingJdk") as String?)?.let { javaHome = it }
        nativeDistributions {
            // Only the Java modules ESSEN uses (from ./gradlew suggestRuntimeModules), so installers stay small.
            modules("java.desktop", "java.instrument", "java.logging", "jdk.unsupported")
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "ESSEN"
            packageVersion = (findProperty("appVersion") as String?) ?: "1.0.0"
            description = "Preserve the essence, remove the unnecessary."
            vendor = "ESSEN"
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            licenseFile.set(rootProject.file("LICENSE"))
            macOS {
                bundleID = "app.essen.desktop"
                iconFile.set(project.file("icons/essen.icns"))
                appCategory = "public.app-category.photography"
            }
            windows {
                iconFile.set(project.file("icons/essen.ico"))
                menu = true
                shortcut = true
                perUserInstall = true
                dirChooser = true
                upgradeUuid = "6F0B5C3A-2E8D-4E7B-9C41-5D2A8E1F7B30"
            }
            linux {
                iconFile.set(project.file("icons/essen.png"))
                packageName = "essen"
                debMaintainer = "essen@users.noreply.github.com"
                menuGroup = "Graphics"
                appCategory = "Graphics"
                shortcut = true
            }
        }
    }
}

tasks.register<JavaExec>("snapshot") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.essen.desktop.SnapshotKt")
    args = (project.findProperty("snapArgs") as String? ?: "").split("|").filter { it.isNotBlank() }
    environment("ESSEN_RUN", project.findProperty("essenRun") as String? ?: "0")
}

// One-off: regenerate shared/src/commonMain/.../EssenIcons.kt. Needs the icon library on the classpath:
//   ./gradlew :desktopApp:dumpIcons -PwithIconLibrary
tasks.register<JavaExec>("dumpIcons") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.essen.desktop.IconDumpKt")
    args = listOf(rootProject.file("shared/src/commonMain/kotlin/app/essen/ui/EssenIcons.kt").path)
}
