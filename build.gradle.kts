plugins {
    id("java")
    id("io.papermc.paperweight.userdev").version("2.0.0-beta.23")
}

group = "com.vanillage.raytraceantixray"
version = "1.18.8"
description = "RayTraceAntiXray"
java.sourceCompatibility = JavaVersion.VERSION_25

repositories {
    mavenLocal()
    mavenCentral()

    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    //paperweight.foliaDevBundle("26.1.2.build.8-stable")
    paperweight.paperDevBundle("26.3.build.147-beta")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito:mockito-core:5.24.0")
}

java {
    // Configure the java toolchain. This allows gradle to auto-provision JDK 25 on systems that only have JDK 8 installed for example.
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))

    // Upstream branch was a multi-module maven project
    sourceSets.getByName("main") {
        java.srcDir("RayTraceAntiXray/src/main/java")
        resources.srcDir("RayTraceAntiXray/src/main/resources")
    }
    sourceSets.getByName("test") {
        java.srcDir("RayTraceAntiXray/src/test/java")
    }
}

tasks {
    compileJava {
        // Set the release flag. This configures what version bytecode the compiler will emit, as well as what JDK APIs are usable.
        // See https://openjdk.java.net/jeps/247 for more information.
        options.release.set(25)
    }
}

tasks.test {
    useJUnitPlatform()
    // Minecraft's logging config writes to ./logs, keep that inside the build directory.
    val testRunDir = layout.buildDirectory.dir("test-run").get().asFile
    workingDir = testRunDir
    doFirst { testRunDir.mkdirs() }
    // Mockito's inline mock maker needs its agent attached explicitly on recent JDKs.
    val testRuntimeClasspath = configurations.testRuntimeClasspath
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-javaagent:" + testRuntimeClasspath.get().single { it.name.startsWith("mockito-core") })
    })
}

tasks.withType<JavaCompile>() {
    options.encoding = "UTF-8"
}
