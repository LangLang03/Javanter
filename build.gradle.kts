plugins {
    application
    jacoco
}

group = "cn.langlang"
version = "2.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass.set("cn.langlang.javanter.Main")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:deprecation,unchecked,rawtypes", "-Werror"))
}

tasks.jar {
    manifest.attributes(
        "Main-Class" to application.mainClass.get(),
        "Implementation-Version" to project.version
    )
}

tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.70".toBigDecimal()
            }
        }
        rule {
            element = "PACKAGE"
            includes = listOf("cn.langlang.javanter.api")
            limit {
                counter = "LINE"
                minimum = "0.90".toBigDecimal()
            }
        }
    }
}

val lintScripts by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Analyze all bundled examples with the built interpreter"
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    val samples = fileTree("scripts") { include("**/*.java") }
    inputs.files(samples)
    args("--lint")
    args(samples.files.sortedBy { it.path })
}

tasks.check {
    dependsOn(lintScripts, tasks.jacocoTestCoverageVerification)
}
