plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.squareup.retrofit2:retrofit:2.11.0")
    testImplementation(kotlin("test-junit"))
}
tasks.test {
    workingDir(rootProject.projectDir.parentFile)
    inputs.dir(rootProject.file("../remote-config"))
    inputs.dir(rootProject.file("app/src/main/assets"))
    inputs.file(rootProject.file("version.txt"))
}
tasks.register<JavaExec>("configTool") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("tv.hongg.ConfigToolKt")
    workingDir(rootProject.projectDir.parentFile)
    args(providers.gradleProperty("operation").orElse("verify").get())
}
