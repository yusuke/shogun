import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.Exec
import org.gradle.language.jvm.tasks.ProcessResources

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

    doFirst {
        val osName = System.getProperty("os.name").lowercase()
        val (jpackageName, argumentFile) = when {
            osName.contains("mac") -> "jpackage" to file("package/jpackage-mac.args")
            osName.contains("linux") -> "jpackage" to file("package/linux/jpackage.args")
            osName.contains("windows") -> "jpackage.exe" to file("package/windows/jpackage.args")
            else -> throw GradleException("Unsupported operating system for jpackage: $osName")
        }
        val inputDirectory = layout.buildDirectory.dir("jpackage-input").get().asFile
        val destinationDirectory = layout.buildDirectory.dir("jpackage").get().asFile
        project.delete(inputDirectory, destinationDirectory)
        inputDirectory.mkdirs()
        project.copy {
            from(tasks.named<Jar>("jar").get().archiveFile)
            into(inputDirectory)
        }
        destinationDirectory.mkdirs()

        val executable = file("${System.getProperty("java.home")}/bin/$jpackageName")
        commandLine(
            executable.absolutePath,
            "--type", jpackageType.get(),
            "--input", inputDirectory.absolutePath,
            "--main-jar", tasks.named<Jar>("jar").get().archiveFileName.get(),
            "--main-class", "shogun.Shogun",
            "--dest", destinationDirectory.absolutePath,
            "--name", "Shogun",
            "--app-version", project.version.toString(),
            "--vendor", "Yusuke Yamamoto",
            "--copyright", "Yusuke Yamamoto",
            "--add-modules", "java.base,java.desktop,java.naming",
            "--java-options", "-Xmx12m",
            "--java-options", "-Xms12m",
            "--java-options", "-XX:+UseSerialGC",
            "@${argumentFile.absolutePath}"
        )
    }
}
