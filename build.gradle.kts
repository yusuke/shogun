import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.Exec
import org.gradle.language.jvm.tasks.ProcessResources
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

plugins {
    java
}

group = "shogun"
version = "2.0.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.rygel:sparkle4j:0.5.6")
    implementation("org.slf4j:slf4j-api:2.0.17")
    implementation("ch.qos.logback:logback-core:1.6.10")
    implementation("ch.qos.logback:logback-classic:1.6.10")
    compileOnly("org.jetbrains:annotations:17.0.0")
    testCompileOnly("org.jetbrains:annotations:17.0.0")

    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.2")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
}

tasks.withType<ProcessResources>().configureEach {
    filteringCharset = "UTF-8"
    filesMatching("version.properties") {
        expand("project" to mapOf("version" to project.version))
    }
    filesMatching("update.properties") {
        expand(
            "sparkleAppcastUrl" to providers.gradleProperty("sparkleAppcastUrl").orElse("").get(),
            "sparklePublicKey" to providers.gradleProperty("sparklePublicKey").orElse("").get()
        )
    }
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("integrationTests")) {
            excludeTags("integration")
        }
    }
    systemProperty("log.path", layout.buildDirectory.dir("logs").get().asFile)
}

tasks.named<Jar>("jar") {
    manifest {
        attributes["Main-Class"] = "shogun.Shogun"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get()
        .filter { it.isFile }
        .map { zipTree(it) })
    exclude(
        "META-INF/*.SF",
        "META-INF/*.DSA",
        "META-INF/*.RSA",
        "META-INF/INDEX.LIST",
        "module-info.class",
        "META-INF/versions/**/module-info.class"
    )
}

fun copySparkle4jUpdaterHelper(appBundle: java.io.File) {
    val sparkle4jJar = configurations.runtimeClasspath.get()
        .singleOrNull { it.name.startsWith("sparkle4j-") && it.extension == "jar" }
        ?: throw GradleException("Sparkle4j was not found on the runtime classpath.")
    val macOSDirectory = appBundle.resolve("Contents/MacOS")
    macOSDirectory.mkdirs()
    project.copy {
        from(zipTree(sparkle4jJar)) {
            include("sparkle4j-updater")
        }
        into(macOSDirectory)
    }
    val helper = macOSDirectory.resolve("sparkle4j-updater")
    if (!helper.isFile || !helper.setExecutable(true, false)) {
        throw GradleException("Could not install executable Sparkle4j helper at ${helper.absolutePath}.")
    }
}

fun signMacOSApp(appBundle: java.io.File) {
    val exitCode = ProcessBuilder("codesign", "--force", "--deep", "--sign", "-", appBundle.absolutePath)
        .inheritIO()
        .start()
        .waitFor()
    if (exitCode != 0) {
        throw GradleException("Could not re-sign macOS app at ${appBundle.absolutePath}.")
    }
}

val graalvmHome = providers.gradleProperty("graalvmHome")
    .orElse(providers.environmentVariable("GRAALVM_HOME"))

tasks.register<Exec>("nativeImage") {
    group = "distribution"
    description = "Builds a native executable with GraalVM Native Image."
    dependsOn(tasks.named("jar"))

    doFirst {
        val configuredHome = graalvmHome.orNull
        val home = configuredHome?.let(::file) ?: file(System.getProperty("java.home"))
        val osName = System.getProperty("os.name").lowercase()
        val executableName = if (osName.contains("windows")) "native-image.exe" else "native-image"
        val nativeImage = home.resolve("bin/$executableName")
        if (!nativeImage.isFile) {
            throw GradleException(
                "GraalVM Native Image was not found at ${nativeImage.absolutePath}. " +
                    "Set GRAALVM_HOME or pass -PgraalvmHome=<GraalVM JDK home>."
            )
        }

        val outputDirectory = layout.buildDirectory.dir("native-image").get().asFile
        outputDirectory.mkdirs()
        workingDir(outputDirectory)
        val applicationJar = tasks.named<Jar>("jar").get().archiveFile.get().asFile
        val arguments = mutableListOf(nativeImage.absolutePath)
        if (osName.contains("mac")) {
            arguments += "--add-opens=java.desktop/sun.lwawt.macosx=ALL-UNNAMED"
        }
        arguments += listOf(
            "-cp", applicationJar.absolutePath,
            "shogun.Shogun",
            "Shogun"
        )
        commandLine(arguments)
    }
}

val nativeAppMacOS = System.getProperty("os.name").lowercase().contains("mac")

tasks.register("nativeApp") {
    group = "distribution"
    description = "Builds a macOS application bundle with GraalVM Native Image."
    if (nativeAppMacOS) {
        dependsOn(tasks.named("nativeImage"))
    }

    doLast {
        val osName = System.getProperty("os.name").lowercase()
        if (!osName.contains("mac")) {
            throw GradleException("nativeApp is supported only on macOS.")
        }

        val nativeImageDirectory = layout.buildDirectory.dir("native-image").get().asFile
        val nativeExecutable = nativeImageDirectory.resolve("Shogun")
        if (!nativeExecutable.isFile) {
            throw GradleException(
                "Native Image executable was not found at ${nativeExecutable.absolutePath}. " +
                    "Run `./gradlew nativeImage` with GRAALVM_HOME or -PgraalvmHome set, or omit -x nativeImage."
            )
        }
        val sharedLibraries = nativeImageDirectory.listFiles()
            ?.filter { it.isFile && it.extension == "dylib" }
            .orEmpty()
        if (sharedLibraries.isEmpty()) {
            throw GradleException(
                "No Native Image macOS shared libraries were found in ${nativeImageDirectory.absolutePath}. " +
                    "Run `./gradlew nativeImage` with GRAALVM_HOME or -PgraalvmHome set, or omit -x nativeImage."
            )
        }

        val buildDirectory = layout.buildDirectory.get().asFile
        val stagingDirectory = Files.createTempDirectory(buildDirectory.toPath(), "native-app-staging-").toFile()
        try {
            val stagedApp = stagingDirectory.resolve("Shogun.app")
            val contentsDirectory = stagedApp.resolve("Contents")
            val executableDirectory = contentsDirectory.resolve("MacOS")
            val resourcesDirectory = contentsDirectory.resolve("Resources")
            executableDirectory.mkdirs()
            resourcesDirectory.mkdirs()

            val stagedExecutable = executableDirectory.resolve(nativeExecutable.name)
            Files.copy(nativeExecutable.toPath(), stagedExecutable.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
            sharedLibraries.forEach { library ->
                Files.copy(library.toPath(), executableDirectory.resolve(library.name).toPath(), StandardCopyOption.COPY_ATTRIBUTES)
            }
            if (!stagedExecutable.setExecutable(true, false)) {
                throw GradleException("Could not mark ${stagedExecutable.absolutePath} executable.")
            }

            val infoPlist = file("package/native-image-Info.plist").readText(Charsets.UTF_8)
                .replace("@APP_VERSION@", project.version.toString())
            contentsDirectory.resolve("Info.plist").writeText(infoPlist, Charsets.UTF_8)
            Files.copy(
                file("package/Shogun.icns").toPath(),
                resourcesDirectory.resolve("Shogun.icns").toPath(),
                StandardCopyOption.COPY_ATTRIBUTES
            )
            copySparkle4jUpdaterHelper(stagedApp)

            val codesign = file("/usr/bin/codesign")
            if (!codesign.isFile) {
                throw GradleException("codesign was not found at ${codesign.absolutePath}.")
            }
            fun runCodesign(vararg arguments: String) {
                val process = ProcessBuilder(listOf(codesign.absolutePath) + arguments)
                    .redirectErrorStream(true)
                    .start()
                val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val exitCode = process.waitFor()
                if (exitCode != 0) {
                    throw GradleException("codesign failed with exit code $exitCode: $output")
                }
            }
            runCodesign("--force", "--deep", "--sign", "-", stagedApp.absolutePath)
            runCodesign("--verify", "--deep", "--strict", "--verbose=2", stagedApp.absolutePath)

            val destinationDirectory = layout.buildDirectory.dir("native-app").get().asFile
            destinationDirectory.mkdirs()
            val destinationApp = destinationDirectory.resolve("Shogun.app")
            val backupDirectory = Files.createTempDirectory(buildDirectory.toPath(), "native-app-previous-").toFile()
            Files.delete(backupDirectory.toPath())

            fun moveDirectory(source: java.io.File, destination: java.io.File) {
                try {
                    Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(source.toPath(), destination.toPath())
                }
            }

            val previousOutputExists = destinationApp.exists()
            if (previousOutputExists) {
                moveDirectory(destinationApp, backupDirectory)
            }
            try {
                moveDirectory(stagedApp, destinationApp)
            } catch (failure: Exception) {
                if (previousOutputExists) {
                    try {
                        moveDirectory(backupDirectory, destinationApp)
                    } catch (restoreFailure: Exception) {
                        failure.addSuppressed(restoreFailure)
                    }
                }
                throw failure
            }
            if (previousOutputExists) {
                project.delete(backupDirectory)
            }
            logger.lifecycle("Created native macOS app at ${destinationApp.absolutePath}")
        } finally {
            project.delete(stagingDirectory)
        }
    }
}

val jpackageType = providers.gradleProperty("jpackageType").orElse("app-image")

tasks.register<Exec>("packageApp") {
    group = "distribution"
    description = "Creates a native application image or installer with jpackage."
    dependsOn(tasks.named("jar"))
    workingDir = projectDir

    var stagingDirectory: java.io.File? = null

    doFirst {
        val osName = System.getProperty("os.name").lowercase()
        val (jpackageName, argumentFile) = when {
            osName.contains("mac") -> "jpackage" to file("package/jpackage-mac.args")
            osName.contains("linux") -> "jpackage" to file("package/linux/jpackage.args")
            osName.contains("windows") -> "jpackage.exe" to file("package/windows/jpackage.args")
            else -> throw GradleException("Unsupported operating system for jpackage: $osName")
        }
        val inputDirectory = layout.buildDirectory.dir("jpackage-input").get().asFile
        project.delete(inputDirectory)
        inputDirectory.mkdirs()
        val buildDirectory = layout.buildDirectory.get().asFile
        buildDirectory.mkdirs()
        stagingDirectory = Files.createTempDirectory(buildDirectory.toPath(), "jpackage-staging-").toFile()
        project.copy {
            from(tasks.named<Jar>("jar").get().archiveFile)
            into(inputDirectory)
        }

        val executable = file("${System.getProperty("java.home")}/bin/$jpackageName")
        commandLine(
            executable.absolutePath,
            "--type", jpackageType.get(),
            "--input", inputDirectory.absolutePath,
            "--main-jar", tasks.named<Jar>("jar").get().archiveFileName.get(),
            "--main-class", "shogun.Shogun",
            "--dest", stagingDirectory!!.absolutePath,
            "--name", "Shogun",
            "--app-version", project.version.toString(),
            "--vendor", "Yusuke Yamamoto",
            "--copyright", "Yusuke Yamamoto",
            "--add-modules", "java.base,java.desktop,java.logging,java.naming,java.net.http,java.prefs",
            "--jlink-options", "--strip-native-commands --strip-debug --no-man-pages --no-header-files --compress zip-6",
            "--java-options", "-Xmx12m",
            "--java-options", "-Xms12m",
            "--java-options", "-XX:+UseSerialGC",
            "@${argumentFile.absolutePath}"
        )
    }

    doLast {
        val stagedOutput = requireNotNull(stagingDirectory)
        if (System.getProperty("os.name").lowercase().contains("mac")) {
            val stagedApp = stagedOutput.resolve("Shogun.app")
            if (stagedApp.isDirectory) {
                copySparkle4jUpdaterHelper(stagedApp)
                signMacOSApp(stagedApp)
            } else {
                logger.lifecycle("Sparkle4j automatic updates require the macOS app-image output; no helper was added.")
            }
        }
        val destinationDirectory = layout.buildDirectory.dir("jpackage").get().asFile
        val buildDirectory = layout.buildDirectory.get().asFile
        val backupDirectory = Files.createTempDirectory(buildDirectory.toPath(), "jpackage-previous-").toFile()
        Files.delete(backupDirectory.toPath())

        fun moveDirectory(source: java.io.File, destination: java.io.File) {
            try {
                Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source.toPath(), destination.toPath())
            }
        }

        val previousOutputExists = destinationDirectory.exists()
        if (previousOutputExists) {
            moveDirectory(destinationDirectory, backupDirectory)
        }
        try {
            moveDirectory(stagedOutput, destinationDirectory)
        } catch (failure: Exception) {
            if (previousOutputExists) {
                try {
                    moveDirectory(backupDirectory, destinationDirectory)
                } catch (restoreFailure: Exception) {
                    failure.addSuppressed(restoreFailure)
                }
            }
            throw failure
        }
        if (previousOutputExists) {
            project.delete(backupDirectory)
        }
    }
}
