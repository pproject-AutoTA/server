plugins {
    java
    id("org.springframework.boot") version "4.1.1"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.autota"
version = "0.0.1-SNAPSHOT"
description = "judge-worker"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Spring for RabbitMQ
    implementation("org.springframework.boot:spring-boot-starter-amqp")
    // 메시지 본문을 직접 읽고 쓴다(contracts/README.md 구현 메모)
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    // 헬스 체크(/actuator/health). K8s가 살아 있는지 본다
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // 보내는 메시지를 contracts/의 JSON Schema로 검증한다
    testImplementation("com.networknt:json-schema-validator:1.5.6")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
