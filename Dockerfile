FROM espressif/idf:v5.5.1

ARG ANDROID_CMDLINE_TOOLS=13114758
ARG ANDROID_API=36
ARG ANDROID_BUILD_TOOLS=36.1.0
ARG GRADLE_VERSION=9.7.1

ENV ANDROID_HOME=/opt/android-sdk
ENV GRADLE_HOME=/opt/gradle
ENV JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
ENV PATH=${GRADLE_HOME}/bin:${ANDROID_HOME}/platform-tools:${ANDROID_HOME}/cmdline-tools/latest/bin:${PATH}

USER root
RUN <<EOF
    apt-get update
    apt-get install -y \
        clang-format \
        libgl1 \
        libosmesa6 \
        locales \
        openjdk-21-jdk-headless \
        sudo \
        udev \
        unzip
    locale-gen en_US.UTF-8
    update-locale LANG=en_US.UTF-8
EOF

# CAD toolchain for mechanical/: build123d, VTK (which renders off-screen
# through OSMesa, libosmesa6 above) and the OCP CAD Viewer bridge. It lives in
# its own virtual environment because every shell activates the ESP-IDF Python
# environment, whose pinned packages it must not disturb. Run the scripts with
# cad-python.
RUN <<EOF
    python3 -m venv /opt/cad
    /opt/cad/bin/pip install --no-cache-dir build123d==0.13.0 vtk==9.7.2 ocp_vscode==4.3.0
    printf '#!/bin/sh\nexec /opt/cad/bin/python "$@"\n' > /usr/local/bin/cad-python
    chmod 0755 /usr/local/bin/cad-python
EOF

RUN <<EOF
    # Add SEGGER J-Link tools (JLinkExe, JLinkGDBServer, JLinkRTTClient, ...)
    wget --post-data 'accept_license_agreement=accepted' \
        -O /tmp/jlink.deb \
        https://www.segger.com/downloads/jlink/JLink_Linux_x86_64.deb
    apt-get install -y /tmp/jlink.deb
    rm /tmp/jlink.deb
EOF

# Android toolchain for android/: the JDK comes from apt above.
RUN <<EOF
    set -e

    # Android SDK: command line tools, one platform and one set of build tools
    mkdir -p ${ANDROID_HOME}/cmdline-tools
    wget -q -O /tmp/cmdline-tools.zip \
        https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS}_latest.zip
    unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_HOME}/cmdline-tools
    mv ${ANDROID_HOME}/cmdline-tools/cmdline-tools ${ANDROID_HOME}/cmdline-tools/latest
    rm /tmp/cmdline-tools.zip

    yes | sdkmanager --licenses > /dev/null
    sdkmanager "platform-tools" "platforms;android-${ANDROID_API}" "build-tools;${ANDROID_BUILD_TOOLS}"

    # The SDK writes licence and repository state back into its own tree. Done
    # here rather than further down, so the tree is not stored a second time.
    chown -R ubuntu:ubuntu ${ANDROID_HOME}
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

    # Allow access to USB devices: serial ports (/dev/ttyUSB*, /dev/ttyACM*) and,
    # for adb, a phone attached with usbipd
    usermod -aG dialout,plugdev ubuntu
EOF

USER ubuntu

RUN echo "source /opt/esp/entrypoint.sh\nset +e" > ~/.bashrc

ENTRYPOINT ["/bin/bash", "-c"]
SHELL ["/bin/bash", "-c"]
CMD ["bin/bash"]
