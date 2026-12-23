plugins { java }

group = "com.peace"
version = "0.1.1"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.maxhenkel.de/repository/public")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.0")
    compileOnly("javazoom:jlayer:1.0.1")
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
