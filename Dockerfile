FROM ubuntu:24.04

ARG ANDROID_CMDLINE_TOOLS=13114758
ARG ANDROID_API=36
ARG ANDROID_BUILD_TOOLS=36.1.0
ARG GRADLE_VERSION=8.14.5

ENV ANDROID_HOME=/opt/android-sdk
ENV GRADLE_HOME=/opt/gradle
ENV JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
ENV PATH=${GRADLE_HOME}/bin:${ANDROID_HOME}/platform-tools:${ANDROID_HOME}/cmdline-tools/latest/bin:${PATH}

USER root
RUN <<EOF
    apt-get update
    apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        git \
        locales \
        openjdk-17-jdk-headless \
        sudo \
        unzip \
        wget
    locale-gen en_US.UTF-8
    update-locale LANG=en_US.UTF-8
    rm -rf /var/lib/apt/lists/*
EOF

RUN <<EOF
    # Android SDK: command line tools, one platform and one set of build tools
    mkdir -p ${ANDROID_HOME}/cmdline-tools
    wget -q -O /tmp/cmdline-tools.zip \
        https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS}_latest.zip
    unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_HOME}/cmdline-tools
    mv ${ANDROID_HOME}/cmdline-tools/cmdline-tools ${ANDROID_HOME}/cmdline-tools/latest
    rm /tmp/cmdline-tools.zip

    yes | sdkmanager --licenses > /dev/null
    sdkmanager "platform-tools" "platforms;android-${ANDROID_API}" "build-tools;${ANDROID_BUILD_TOOLS}"
EOF

RUN <<EOF
    # Gradle, so the wrapper can be regenerated and the project built without one
    wget -q -O /tmp/gradle.zip https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip
    unzip -q /tmp/gradle.zip -d /opt
    mv /opt/gradle-${GRADLE_VERSION} ${GRADLE_HOME}
    rm /tmp/gradle.zip
EOF

RUN <<EOF
    # Add user account to sudoers
    echo ubuntu ' ALL = NOPASSWD: ALL' > /etc/sudoers.d/ubuntu
    chmod 0440 /etc/sudoers.d/ubuntu

    # The SDK writes licence and repository state back into its own tree
    chown -R ubuntu:ubuntu ${ANDROID_HOME}

    # Allow access to USB devices, so adb can reach a phone attached with usbipd
    usermod -aG plugdev ubuntu
EOF

USER ubuntu

ENTRYPOINT ["/bin/bash", "-c"]
SHELL ["/bin/bash", "-c"]
CMD ["bin/bash"]
