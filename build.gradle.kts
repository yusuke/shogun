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
version = "1.0.11"

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.slf4j:slf4j-api:2.0.17")
    implementation("ch.qos.logback:logback-core:1.5.34")
    implementation("ch.qos.logback:logback-classic:1.5.34")
    compileOnly("org.jetbrains:annotations:17.0.0")
    testCompileOnly("org.jetbrains:annotations:17.0.0")

    testImplementation("org.junit.jupiter:junit-jupiter:5.5.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.5.0")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(27)
    options.encoding = "UTF-8"
}

tasks.withType<ProcessResources>().configureEach {
    filteringCharset = "UTF-8"
    filesMatching("version.properties") {
        expand("project" to mapOf("version" to project.version))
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
            "--add-modules", "java.base,java.desktop,java.naming",
            "--jlink-options", "--strip-native-commands --strip-debug --no-man-pages --no-header-files --compress zip-6",
            "--java-options", "-Xmx12m",
            "--java-options", "-Xms12m",
            "--java-options", "-XX:+UseSerialGC",
            "@${argumentFile.absolutePath}"
        )
    }

    doLast {
        val stagedOutput = requireNotNull(stagingDirectory)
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
