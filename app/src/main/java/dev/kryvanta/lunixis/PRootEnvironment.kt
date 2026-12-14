// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import android.os.Environment
import android.system.Os
import dev.kryvanta.lunixis.gpu.EffectiveGpuConfig
import dev.kryvanta.lunixis.gpu.GpuDriverMode
import dev.kryvanta.lunixis.gpu.GpuProbe
import dev.kryvanta.lunixis.gpu.MesaDriverInstaller
import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.runtime.DistroEntry
import dev.kryvanta.lunixis.runtime.PackageManagerType
import dev.kryvanta.lunixis.session.shizuku.RootPrivilegeHelper
import java.io.File
import java.nio.file.Files

/**
 * Configures native library symlinks, shared /tmp X11 socket bindings, fake /proc nodes,
 * fast APT configuration, and PRoot launch arguments for Ubuntu 24.04 ARM64 without root.
 */
class PRootEnvironment(context: Context) {

    private val appContext = context.applicationContext
    val filesRoot: File = appContext.filesDir
    val nativeLibDir: File = File(appContext.applicationInfo.nativeLibraryDir)
    @Volatile
    var activeDistro: DistroEntry = DistroCatalog.UBUNTU_24_04_ARM64
    val rootfsDir: File
        get() = File(filesRoot, "rootfs/${activeDistro.id}")
    val sharedTmpDir: File = File(filesRoot, "tmp")
    val shmDir: File = File(filesRoot, "shm")
    val prootTmpDir: File = File(filesRoot, "proot-tmp")
    private val runtimeLibDir: File = File(filesRoot, "lib")
    private val procFakeDir: File = File(filesRoot, "proc-fake")

    val prootBinary: File = File(nativeLibDir, "libproot.so")
    private val prootLoader: File = File(nativeLibDir, "libproot-loader.so")
    private val prootLoader32: File = File(nativeLibDir, "libproot-loader32.so")

    fun ensureHostDirectories() {
        runtimeLibDir.mkdirs()
        sharedTmpDir.mkdirs()
        shmDir.mkdirs()
        File(sharedTmpDir, ".X11-unix").mkdirs()
        prootTmpDir.mkdirs()
        procFakeDir.mkdirs()

        ensureSymlink(File(nativeLibDir, "libtalloc.so"), File(runtimeLibDir, "libtalloc.so.2"))
        ensureSymlink(File(nativeLibDir, "libandroid-shmem.so"), File(runtimeLibDir, "libandroid-shmem.so"))
        writeFakeProcFiles()
    }

    fun isMesaInstalled(): Boolean = MesaDriverInstaller.isInstalled(rootfsDir)

    fun isPulseAudioInstalled(): Boolean = File(rootfsDir, "usr/bin/pulseaudio").exists()

    fun effectiveGpuConfig(settings: LunixisSettings = LunixisSettings()): EffectiveGpuConfig =
        GpuProbe.resolveConfig(
            requestedMode = settings.gpuDriverMode,
            hardware = GpuProbe.detectHardware(),
            mesaInstalled = isMesaInstalled(),
            safeMode = settings.safeMode,
        )

    fun prepareRootfs(settings: LunixisSettings = LunixisSettings()) {
        ensureHostDirectories()
        listOf(
            "root", "root/.config/pulse", "tmp", "var/tmp", "dev", "proc", "sys", "mnt/sdcard",
            "usr/sbin", "etc/apt/apt.conf.d", "etc/dpkg/dpkg.cfg.d", "etc/profile.d", "etc/pulse",
        ).forEach { File(rootfsDir, it).mkdirs() }

        if (DistroRepository.hasGuestShell(rootfsDir)) {
            MesaDriverInstaller.ensureInstalled(appContext, rootfsDir)
        }

        val resolv = File(rootfsDir, "etc/resolv.conf")
        if (Files.isSymbolicLink(resolv.toPath())) {
            runCatching { Os.remove(resolv.absolutePath) }
            resolv.delete()
        }
        if (!resolv.exists() || resolv.length() == 0L) {
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }

        val hosts = File(rootfsDir, "etc/hosts")
        if (!hosts.exists()) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
        }

        val policyRcFile = File(rootfsDir, "usr/sbin/policy-rc.d")
        val policyWrote = writeTextIfChanged(policyRcFile, "#!/bin/sh\nexit 101\n")
        if (policyWrote || !policyRcFile.canExecute()) {
            runCatching { Os.chmod(policyRcFile.absolutePath, 0b111_101_101) }
            policyRcFile.setExecutable(true, false)
        }

        val gtkConfig = File(rootfsDir, "root/.config/gtk-3.0/settings.ini")
        writeTextIfChanged(
            gtkConfig,
            "[Settings]\n" +
                "gtk-theme-name=Arc-Dark\n" +
                "gtk-icon-theme-name=Tango\n" +
                "gtk-application-prefer-dark-theme=1\n" +
                "gtk-font-name=DejaVu Sans 10\n",
        )

        writeTextIfChanged(
            File(rootfsDir, "etc/dpkg/dpkg.cfg.d/01_lunixis_fast"),
            "force-unsafe-io\n" +
                "path-exclude=/usr/share/doc/*\n" +
                "path-exclude=/usr/share/man/*\n" +
                "path-exclude=/usr/share/info/*\n" +
                "path-exclude=/usr/share/groff/*\n" +
                "path-exclude=/usr/share/lintian/*\n" +
                "path-exclude=/usr/share/locale/*\n" +
                "path-include=/usr/share/locale/en*\n" +
                "path-include=/usr/share/locale/vi*\n",
        )

        writeTextIfChanged(
            File(rootfsDir, "etc/apt/apt.conf.d/99lunixis-proot"),
            "APT::Sandbox::User \"root\";\n" +
                "APT::Install-Recommends \"false\";\n" +
                "Acquire::Languages \"none\";\n" +
                "Acquire::Retries \"3\";\n" +
                "Acquire::http::Pipeline-Depth \"5\";\n" +
                "Dpkg::Options { \"--force-unsafe-io\"; };\n",
        )
        val gpuCfg = effectiveGpuConfig(settings)
        val profileExports = buildString {
            for ((k, v) in buildGuestEnv(settings, includeExtraEnv = false, includeOmp = false, gpuCfg = gpuCfg)) {
                appendLine("export $k=\"$v\"")
            }
        }
        writeTextIfChanged(File(rootfsDir, "etc/profile.d/lunixis.sh"), profileExports)
        writePulseAudioConfigs(settings)
        writeDesktopConfigsAndLaunchers(settings, gpuCfg)

        val autostartFile = File(rootfsDir, "root/.lunixis_autostart.sh")
        if (settings.autostartScript.isNotBlank()) {
            val scriptBody = "#!/bin/sh\n${settings.autostartScript.trim()}\n"
            val autoWrote = writeTextIfChanged(autostartFile, scriptBody)
            if (autoWrote || !autostartFile.canExecute()) {
                runCatching { Os.chmod(autostartFile.absolutePath, 0b111_101_101) }
                autostartFile.setExecutable(true, false)
            }
        } else if (autostartFile.exists()) {
            autostartFile.delete()
        }

        val androidLink = File(rootfsDir, "root/Android")
        if (settings.shareAndroidStorage) {
            ensureRawSymlink("/mnt/sdcard", androidLink)
        } else if (Files.isSymbolicLink(androidLink.toPath())) {
            androidLink.delete()
        }
        syncAndroidGroupsToEtcGroup()
    }

    fun hostEnvironmentMap(settings: LunixisSettings = LunixisSettings()): Map<String, String> {
        ensureHostDirectories()
        val env = linkedMapOf(
            "LD_LIBRARY_PATH" to "${runtimeLibDir.absolutePath}:${nativeLibDir.absolutePath}",
            "TMPDIR" to prootTmpDir.absolutePath,
            "PROOT_TMP_DIR" to prootTmpDir.absolutePath,
        )
        if (settings.prootNoSeccomp || settings.safeMode) {
            env["PROOT_NO_SECCOMP"] = "1"
        }
        if (prootLoader.exists()) {
            env["PROOT_LOADER"] = prootLoader.absolutePath
        }
        if (prootLoader32.exists()) {
            env["PROOT_LOADER_32"] = prootLoader32.absolutePath
        }
        return env
    }

    fun hostEnvironmentArray(settings: LunixisSettings = LunixisSettings()): Array<String> =
        hostEnvironmentMap(settings).entries.map { "${it.key}=${it.value}" }.toTypedArray()

    fun buildCommand(
        guestArgs: List<String>,
        settings: LunixisSettings = LunixisSettings(),
    ): List<String> {
        ensureHostDirectories()
        if (settings.executionBackend == ExecutionBackend.CHROOT_ROOT &&
            !settings.safeMode &&
            RootPrivilegeHelper.isRootAvailable()
        ) {
            return buildChrootCommand(guestArgs, settings)
        }
        val cmd = mutableListOf(
            prootBinary.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "--sysvipc",
            "-0",
            "-r", rootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/dev/urandom:/dev/random",
            "-b", "${File(procFakeDir, "loadavg").absolutePath}:/proc/loadavg",
            "-b", "${File(procFakeDir, "stat").absolutePath}:/proc/stat",
            "-b", "${File(procFakeDir, "uptime").absolutePath}:/proc/uptime",
            "-b", "${File(procFakeDir, "version").absolutePath}:/proc/version",
            "-b", "${File(procFakeDir, "vmstat").absolutePath}:/proc/vmstat",
            "-b", "${sharedTmpDir.absolutePath}:/tmp",
            "-b", "${shmDir.absolutePath}:/dev/shm",
            "-w", "/root",
        )
        if (settings.shareAndroidStorage) {
            val sharedStorage = Environment.getExternalStorageDirectory()
            if (sharedStorage.exists()) {
                File(rootfsDir, "mnt/sdcard").mkdirs()
                cmd.add("-b")
                cmd.add("${sharedStorage.absolutePath}:/mnt/sdcard")
            }
        }
        cmd.addAll(settings.parseExtraProotArgs())
        cmd.addAll(listOf("/usr/bin/env", "-i"))
        for ((k, v) in buildGuestEnv(settings)) {
            cmd.add("$k=$v")
        }
        cmd.addAll(guestArgs)
        return cmd
    }

    fun buildChrootScript(
        guestArgs: List<String>,
        settings: LunixisSettings = LunixisSettings(),
    ): String {
        val envVars = buildGuestEnv(settings).map { (k, v) -> "$k=$v" }
        val sdcardDir = if (settings.shareAndroidStorage) {
            Environment.getExternalStorageDirectory().takeIf { it.exists() }?.absolutePath
        } else {
            null
        }
        return buildChrootScript(
            rootfs = rootfsDir.absolutePath,
            sharedTmp = sharedTmpDir.absolutePath,
            shmDir = shmDir.absolutePath,
            sdcardDir = sdcardDir,
            guestArgs = guestArgs,
            envVars = envVars,
            niceLevel = when (settings.performanceProfile) {
                PerformanceProfile.POWER_SAVER -> 5
                PerformanceProfile.BALANCED -> null
                PerformanceProfile.MAX_PERFORMANCE -> -5
            },
            cpuAffinityMask = if (settings.performanceProfile == PerformanceProfile.MAX_PERFORMANCE) {
                DeviceProbe.detectBigCoreHexMask().ifEmpty { null }
            } else {
                null
            },
        )
    }

    fun buildChrootCommand(
        guestArgs: List<String>,
        settings: LunixisSettings = LunixisSettings(),
    ): List<String> {
        val script = buildChrootScript(guestArgs, settings)
        return listOf(
            "/system/bin/sh",
            "-c",
            RootPrivilegeHelper.wrapSuCommand(script),
        )
    }

    private fun shouldDisableDri3(settings: LunixisSettings, gpuCfg: EffectiveGpuConfig): Boolean =
        !(settings.experimentalDri3 && !settings.safeMode && gpuCfg.resolvedMode == GpuDriverMode.TURNIP_ZINK)

    private fun buildGuestEnv(
        settings: LunixisSettings,
        includeExtraEnv: Boolean = true,
        includeOmp: Boolean = true,
        gpuCfg: EffectiveGpuConfig = effectiveGpuConfig(settings),
    ): List<Pair<String, String>> = buildList {
        if (includeOmp) {
            add("HOME" to "/root")
            add("TERM" to "xterm-256color")
            add("PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            add("LANG" to "C.UTF-8")
        }
        add("DISPLAY" to ":0")
        add("XDG_RUNTIME_DIR" to "/tmp")
        add("TZ" to hostTimeZoneId())
        add("GTK_THEME" to "Arc-Dark")
        add("NO_AT_BRIDGE" to "1")
        add("GDK_BACKEND" to "x11")
        add("GSK_RENDERER" to "cairo")
        if (shouldDisableDri3(settings, gpuCfg)) {
            add("LIBGL_DRI3_DISABLE" to "1")
        }
        add("G_SLICE" to "always-malloc")
        add("MALLOC_ARENA_MAX" to "2")
        if (includeOmp) {
            val threads = effectiveOmpThreads(settings).toString()
            add("OMP_NUM_THREADS" to threads)
            if (gpuCfg.resolvedMode == GpuDriverMode.SOFTWARE_LLVMPIPE) {
                add("LP_NUM_THREADS" to threads)
            }
        }
        for ((k, v) in gpuCfg.envVars) {
            add(k to v)
        }
        if (settings.audioEnabled) {
            add("PULSE_SERVER" to "unix:/tmp/pulse-native")
        }
        if (includeExtraEnv) {
            for ((k, v) in settings.parseExtraEnvVars()) {
                add(k to v)
            }
        }
    }

    fun shellCommand(settings: LunixisSettings = LunixisSettings()): List<String> =
        buildCommand(listOf(resolvedGuestShell(), "-l"), settings)

    fun installXfceCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val cmd = if (activeDistro.packageManager == PackageManagerType.APK) {
            "apk update && apk add --no-cache " +
                "bash xfwm4 xfce4-panel xfce4-session xfce4-settings xfdesktop xfce4-terminal " +
                "thunar mousepad dbus-x11 xsetroot setxkbmap font-noto font-dejavu " +
                "pulseaudio pulseaudio-utils " +
                "mesa-vulkan-freedreno mesa-dri-gallium firefox || " +
                "(apk add --no-cache bash xfwm4 xfce4-panel xfce4-session xfce4-settings xfdesktop " +
                "xfce4-terminal thunar dbus-x11 xsetroot font-dejavu pulseaudio pulseaudio-utils)"
        } else {
            val ubuntuCodename = when {
                activeDistro.id.startsWith("ubuntu-22.04") -> "jammy"
                activeDistro.id.startsWith("ubuntu-26.04") -> "resolute"
                else -> "noble"
            }
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends ca-certificates wget && " +
                "mkdir -p /etc/apt/keyrings /etc/apt/sources.list.d /etc/apt/preferences.d && " +
                "rm -f /etc/apt/sources.list.d/mozilla.sources /etc/apt/preferences.d/mozilla && " +
                "(if wget -qO /etc/apt/keyrings/xtradeb.asc 'https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x5301FA4FD93244FBC6F6149982BB6851C64F6880'; then " +
                "printf 'Types: deb\\nURIs: https://ppa.launchpadcontent.net/xtradeb/apps/ubuntu\\nSuites: $ubuntuCodename\\nComponents: main\\nArchitectures: arm64\\nSigned-By: /etc/apt/keyrings/xtradeb.asc\\n' > /etc/apt/sources.list.d/xtradeb.sources && " +
                "printf 'Package: chromium*\\nPin: origin ppa.launchpadcontent.net\\nPin-Priority: 1001\\n' > /etc/apt/preferences.d/xtradeb && " +
                "apt-get update || rm -f /etc/apt/sources.list.d/xtradeb.sources /etc/apt/preferences.d/xtradeb; fi) && " +
                "apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends " +
                "xfwm4 xfce4-panel xfce4-session xfce4-settings xfdesktop4 xfce4-terminal " +
                "thunar mousepad galculator xfce4-appfinder xfce4-taskmanager " +
                "pulseaudio pulseaudio-utils " +
                "arc-theme tango-icon-theme fonts-dejavu-core dbus-x11 x11-xserver-utils xkb-data && " +
                "(DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends chromium || " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends falkon || true) && " +
                "(update-alternatives --install /usr/bin/x-www-browser x-www-browser /usr/local/bin/lunixis-open-web 200 || true)"
        }
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun installDesktopCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        if (settings.desktopEnvironment == DesktopEnvironment.XFCE4) {
            return installXfceCommand(settings)
        }
        val cmd = buildDesktopInstallScript(settings.desktopEnvironment, activeDistro.packageManager)
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun startDesktopCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val autostartHook = autostartHookScript(settings.safeMode)
        val sessionCmd = buildDesktopStartScript(settings.desktopEnvironment)
        return buildCommand(
            listOf(
                resolvedGuestShell(), "-lc",
                "${audioPreamble(settings)}${autostartHook}$sessionCmd",
            ),
            settings,
        )
    }

    fun startHeadlessCommand(settings: LunixisSettings = LunixisSettings()): List<String> = buildCommand(
        listOf(
            resolvedGuestShell(), "-c",
            buildHeadlessCommandScript(settings.safeMode),
        ),
        settings,
    )

    fun installGpuToolsCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val cmd = if (activeDistro.packageManager == PackageManagerType.APK) {
            "apk update && apk add --no-cache vulkan-tools mesa-demos mesa-vulkan-freedreno"
        } else {
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends vulkan-tools mesa-utils libglx0 libegl1 libvulkan1"
        }
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun installAudioToolsCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val cmd = if (activeDistro.packageManager == PackageManagerType.APK) {
            "apk update && apk add --no-cache pulseaudio pulseaudio-utils"
        } else {
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends pulseaudio pulseaudio-utils"
        }
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun installVietnameseFontsCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val cmd = if (activeDistro.packageManager == PackageManagerType.APK) {
            "apk update && apk add --no-cache font-noto font-dejavu"
        } else {
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends " +
                "fonts-noto-core fonts-dejavu-core locales fcitx5 fcitx5-unikey && " +
                "sed -i 's/^# *en_US.UTF-8/en_US.UTF-8/; s/^# *vi_VN.UTF-8/vi_VN.UTF-8/' /etc/locale.gen && " +
                "locale-gen"
        }
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun installAndStartSshCommand(settings: LunixisSettings = LunixisSettings()): List<String> {
        val sshSetup = "ssh-keygen -A && mkdir -p /run/sshd && " +
            "(grep -q '^Port ' /etc/ssh/sshd_config && sed -i 's/^Port .*/Port 2222/' /etc/ssh/sshd_config || echo 'Port 2222' >> /etc/ssh/sshd_config) && " +
            "(grep -q '^ListenAddress ' /etc/ssh/sshd_config && sed -i 's/^ListenAddress .*/ListenAddress 127.0.0.1/' /etc/ssh/sshd_config || echo 'ListenAddress 127.0.0.1' >> /etc/ssh/sshd_config) && " +
            "(grep -q '^PermitRootLogin ' /etc/ssh/sshd_config && sed -i 's/^PermitRootLogin .*/PermitRootLogin yes/' /etc/ssh/sshd_config || echo 'PermitRootLogin yes' >> /etc/ssh/sshd_config) && " +
            "PASS=\$(tr -dc 'A-Za-z0-9' </dev/urandom | head -c 16) && " +
            "printf 'root:%s\\n' \"\$PASS\" | chpasswd && " +
            "/usr/sbin/sshd -p 2222 && " +
            "echo \"SSH ready on 127.0.0.1:2222 (user=root pass=\$PASS) - use: adb forward tcp:2222 tcp:2222\""
        val cmd = if (activeDistro.packageManager == PackageManagerType.APK) {
            "apk update && apk add --no-cache openssh && $sshSetup"
        } else {
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends openssh-server && $sshSetup"
        }
        return buildCommand(listOf(resolvedGuestShell(), "-c", cmd), settings)
    }

    fun gpuDiagnosticCommand(settings: LunixisSettings = LunixisSettings()): List<String> = buildCommand(
        listOf(
            resolvedGuestShell(), "-c",
            "{ echo '=== GPU ENV ==='; env | grep -E 'VK_ICD|GALLIUM|MESA|LIBGL|LD_LIBRARY|TU_DEBUG|ZINK' || true; " +
                "echo '=== KGSL ==='; ls -l /dev/kgsl-3d0 2>&1 || true; " +
                "echo '=== VULKANINFO ==='; if command -v vulkaninfo >/dev/null 2>&1; then vulkaninfo --summary 2>&1 | head -n 45; else echo 'vulkaninfo not installed'; fi; " +
                "echo '=== EGLINFO ==='; if command -v eglinfo >/dev/null 2>&1; then eglinfo -B 2>&1 | head -n 35; else echo 'eglinfo not installed'; fi; " +
                "echo '=== GLXINFO ==='; if command -v glxinfo >/dev/null 2>&1; then glxinfo -B 2>&1 | head -n 20; else echo 'glxinfo not installed'; fi; } | tee /root/lunixis-gpu-report.txt",
        ),
        settings,
    )

    fun startCodeServerCommand(settings: LunixisSettings = LunixisSettings(), port: Int = 8080): List<String> =
        guestShellScriptCommand(buildCodeServerStartScript(port), settings)

    fun startPulseAudioCommand(settings: LunixisSettings = LunixisSettings()): List<String> =
        guestShellScriptCommand(audioPreamble(settings), settings)

    fun guestShellScriptCommand(script: String, settings: LunixisSettings = LunixisSettings()): List<String> =
        buildCommand(listOf(resolvedGuestShell(), "-c", script), settings)

    fun buildChrootUnmountScript(): String = buildString {
        val q = RootPrivilegeHelper::shellSingleQuote
        val root = rootfsDir.absolutePath
        for (rel in listOf("mnt/sdcard", "tmp", "dev/shm", "dev/pts", "dev", "sys", "proc")) {
            append("umount -l ").append(q("$root/$rel")).append(" >/dev/null 2>&1 || true; ")
        }
    }

    private fun resolvedGuestShell(): String {
        val preferred = activeDistro.shellPath.trimStart('/')
        return if (File(rootfsDir, preferred).exists()) {
            activeDistro.shellPath
        } else if (File(rootfsDir, "bin/bash").exists()) {
            "/bin/bash"
        } else {
            "/bin/sh"
        }
    }

    private fun effectiveOmpThreads(settings: LunixisSettings): Int {
        val total = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return when (settings.performanceProfile) {
            PerformanceProfile.POWER_SAVER -> maxOf(1, total / 2)
            PerformanceProfile.BALANCED -> total
            PerformanceProfile.MAX_PERFORMANCE -> total
        }
    }

    private fun writeTextIfChanged(file: File, content: String): Boolean {
        file.parentFile?.mkdirs()
        if (file.isFile) {
            val existing = runCatching { file.readText() }.getOrNull()
            if (existing == content) return false
        }
        file.writeText(content)
        return true
    }

    private fun writePulseAudioConfigs(settings: LunixisSettings) {
        val pulseEtcDir = File(rootfsDir, "etc/pulse").apply { mkdirs() }
        writeTextIfChanged(
            File(pulseEtcDir, "lunixis.pa"),
            "load-module module-null-sink sink_name=auto_null sink_properties=device.description=Lunixis_Audio rate=44100 format=s16le channels=2\n" +
                "set-default-sink auto_null\n" +
                "load-module module-native-protocol-unix auth-anonymous=1 socket=/tmp/pulse-native\n" +
                "load-module module-native-protocol-tcp auth-ip-acl=127.0.0.1 auth-anonymous=1 port=4713 listen=127.0.0.1\n" +
                "load-module module-simple-protocol-tcp rate=44100 format=s16le channels=2 source=auto_null.monitor record=true playback=false port=4714 listen=127.0.0.1\n",
        )
        val clientPulseDir = File(rootfsDir, "root/.config/pulse").apply { mkdirs() }
        val clientConf = buildString {
            appendLine("autospawn = no")
            appendLine("enable-shm = no")
            if (settings.audioEnabled) {
                appendLine("default-server = unix:/tmp/pulse-native")
            }
        }
        writeTextIfChanged(File(clientPulseDir, "client.conf"), clientConf)
    }

    private fun audioPreamble(settings: LunixisSettings): String {
        if (!settings.audioEnabled) return ""
        return "if command -v pulseaudio >/dev/null 2>&1; then " +
            "mkdir -p /tmp/pulse && chmod 700 /tmp/pulse; " +
            "env -u PULSE_SERVER pulseaudio --kill >/dev/null 2>&1 || true; " +
            "rm -f /tmp/pulse-native /tmp/pulse/pid /tmp/pulse/native; " +
            "env -u PULSE_SERVER pulseaudio -n -F /etc/pulse/lunixis.pa " +
            "--daemonize=yes --exit-idle-time=-1 --disable-shm=yes " +
            "--realtime=no --high-priority=no " +
            "--log-target=file:/tmp/lunixis-pulseaudio.log --log-level=notice " +
            "|| true; " +
            "fi; "
    }

    private fun writeDesktopConfigsAndLaunchers(settings: LunixisSettings, gpuCfg: EffectiveGpuConfig) {
        val binDir = File(rootfsDir, "usr/local/bin").apply { mkdirs() }
        val audioEnabled = settings.audioEnabled
        val disableDri3 = shouldDisableDri3(settings, gpuCfg)
        val chromiumFlags = chromiumFlagsFor(gpuCfg)
        writeAppLauncher(binDir, "lunixis-open-apps", "xfce4-appfinder", audioEnabled = audioEnabled, disableDri3 = disableDri3)
        writeAppLauncher(binDir, "lunixis-open-term", "xfce4-terminal", audioEnabled = audioEnabled, disableDri3 = disableDri3)
        writeAppLauncher(binDir, "lunixis-open-files", "thunar", fallbackBinary = "pcmanfm", audioEnabled = audioEnabled, disableDri3 = disableDri3)
        writeAppLauncher(binDir, "lunixis-open-editor", "mousepad", audioEnabled = audioEnabled, disableDri3 = disableDri3)
        writeAppLauncher(
            binDir,
            "lunixis-open-web",
            "chromium",
            fallbackBinary = "chromium-browser",
            extraArgs = chromiumFlags,
            useExec = true,
            audioEnabled = audioEnabled,
            disableDri3 = disableDri3,
        )
        writeAppLauncher(binDir, "lunixis-open-calc", "galculator", audioEnabled = audioEnabled, disableDri3 = disableDri3)
        writeAppLauncher(binDir, "lunixis-open-tasks", "xfce4-taskmanager", audioEnabled = audioEnabled, disableDri3 = disableDri3)

        writeChromiumDefaults(chromiumFlags)
        writeDisabledAutostartOverrides()

        val xfceRoot = File(rootfsDir, "root/.config/xfce4").apply { mkdirs() }
        writeTextIfChanged(
            File(xfceRoot, "helpers.rc"),
            "WebBrowser=custom-WebBrowser\n" +
                "FileManager=thunar\n" +
                "TerminalEmulator=xfce4-terminal\n",
        )
        val helperDesktopDir = File(rootfsDir, "root/.local/share/xfce4/helpers").apply { mkdirs() }
        writeTextIfChanged(
            File(helperDesktopDir, "custom-WebBrowser.desktop"),
            """
            |[Desktop Entry]
            |NoDisplay=true
            |Version=1.0
            |Encoding=UTF-8
            |Type=X-XFCE-Helper
            |X-XFCE-Category=WebBrowser
            |X-XFCE-CommandsWithParameter=/usr/local/bin/lunixis-open-web "%s"
            |Icon=chromium
            |Name=Chromium Web Browser
            |X-XFCE-Commands=/usr/local/bin/lunixis-open-web
            """.trimMargin() + "\n",
        )

        val panelDir = File(xfceRoot, "panel").apply { mkdirs() }
        writePanelLauncher(panelDir, 2, "lunixis-web.desktop", "Chromium", "/usr/local/bin/lunixis-open-web", "web-browser")

        val xfceMarker = File(xfceRoot, ".lunixis_xfce_v3")
        if (!xfceMarker.exists()) {
            val xfconfDir = File(xfceRoot, "xfconf/xfce-perchannel-xml").apply { mkdirs() }
            File(xfconfDir, "xfwm4.xml").writeText(
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<channel name="xfwm4" version="1.0">
                |  <property name="general" type="empty">
                |    <property name="use_compositing" type="bool" value="false"/>
                |    <property name="theme" type="string" value="Arc-Dark"/>
                |    <property name="title_font" type="string" value="DejaVu Sans Bold 10"/>
                |    <property name="show_frame_shadow" type="bool" value="false"/>
                |    <property name="show_popup_shadow" type="bool" value="false"/>
                |    <property name="show_dock_shadow" type="bool" value="false"/>
                |    <property name="cycle_preview" type="bool" value="false"/>
                |    <property name="sync_to_vblank" type="bool" value="false"/>
                |  </property>
                |</channel>
                """.trimMargin() + "\n"
            )
            File(xfconfDir, "xsettings.xml").writeText(
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<channel name="xsettings" version="1.0">
                |  <property name="Net" type="empty">
                |    <property name="ThemeName" type="string" value="Arc-Dark"/>
                |    <property name="IconThemeName" type="string" value="Tango"/>
                |  </property>
                |  <property name="Gtk" type="empty">
                |    <property name="FontName" type="string" value="DejaVu Sans 10"/>
                |  </property>
                |  <property name="Xft" type="empty">
                |    <property name="Antialias" type="int" value="1"/>
                |    <property name="Hinting" type="int" value="1"/>
                |    <property name="HintStyle" type="string" value="hintslight"/>
                |  </property>
                |</channel>
                """.trimMargin() + "\n"
            )
            File(xfconfDir, "xfce4-desktop.xml").writeText(
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<channel name="xfce4-desktop" version="1.0">
                |  <property name="backdrop" type="empty">
                |    <property name="screen0" type="empty">
                |      <property name="monitorscreen" type="empty">
                |        <property name="workspace0" type="empty">
                |          <property name="color-style" type="int" value="0"/>
                |          <property name="image-style" type="int" value="0"/>
                |          <property name="rgba1" type="array">
                |            <value type="double" value="0.055"/>
                |            <value type="double" value="0.067"/>
                |            <value type="double" value="0.090"/>
                |            <value type="double" value="1.0"/>
                |          </property>
                |        </property>
                |      </property>
                |    </property>
                |  </property>
                |  <property name="desktop-icons" type="empty">
                |    <property name="file-icons" type="empty">
                |      <property name="show-filesystem" type="bool" value="false"/>
                |      <property name="show-removable" type="bool" value="false"/>
                |      <property name="show-trash" type="bool" value="false"/>
                |      <property name="show-home" type="bool" value="true"/>
                |    </property>
                |  </property>
                |</channel>
                """.trimMargin() + "\n"
            )
            writePanelLauncher(panelDir, 3, "lunixis-files.desktop", "Files", "/usr/local/bin/lunixis-open-files", "system-file-manager")
            writePanelLauncher(panelDir, 4, "lunixis-term.desktop", "Terminal", "/usr/local/bin/lunixis-open-term", "utilities-terminal")
            writePanelLauncher(panelDir, 5, "lunixis-editor.desktop", "Mousepad", "/usr/local/bin/lunixis-open-editor", "accessories-text-editor")

            File(xfconfDir, "xfce4-panel.xml").writeText(
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<channel name="xfce4-panel" version="1.0">
                |  <property name="configver" type="int" value="2"/>
                |  <property name="panels" type="array">
                |    <value type="int" value="1"/>
                |    <property name="dark-mode" type="bool" value="true"/>
                |    <property name="panel-1" type="empty">
                |      <property name="position" type="string" value="p=10;x=0;y=0"/>
                |      <property name="length" type="uint" value="100"/>
                |      <property name="position-locked" type="bool" value="true"/>
                |      <property name="size" type="uint" value="38"/>
                |      <property name="plugin-ids" type="array">
                |        <value type="int" value="1"/>
                |        <value type="int" value="2"/>
                |        <value type="int" value="3"/>
                |        <value type="int" value="4"/>
                |        <value type="int" value="5"/>
                |        <value type="int" value="6"/>
                |        <value type="int" value="7"/>
                |        <value type="int" value="8"/>
                |        <value type="int" value="9"/>
                |        <value type="int" value="10"/>
                |      </property>
                |    </property>
                |  </property>
                |  <property name="plugins" type="empty">
                |    <property name="plugin-1" type="string" value="applicationsmenu">
                |      <property name="button-title" type="string" value="Menu"/>
                |      <property name="show-button-title" type="bool" value="true"/>
                |    </property>
                |    <property name="plugin-2" type="string" value="launcher">
                |      <property name="items" type="array">
                |        <value type="string" value="lunixis-web.desktop"/>
                |      </property>
                |    </property>
                |    <property name="plugin-3" type="string" value="launcher">
                |      <property name="items" type="array">
                |        <value type="string" value="lunixis-files.desktop"/>
                |      </property>
                |    </property>
                |    <property name="plugin-4" type="string" value="launcher">
                |      <property name="items" type="array">
                |        <value type="string" value="lunixis-term.desktop"/>
                |      </property>
                |    </property>
                |    <property name="plugin-5" type="string" value="launcher">
                |      <property name="items" type="array">
                |        <value type="string" value="lunixis-editor.desktop"/>
                |      </property>
                |    </property>
                |    <property name="plugin-6" type="string" value="separator">
                |      <property name="style" type="uint" value="1"/>
                |    </property>
                |    <property name="plugin-7" type="string" value="tasklist">
                |      <property name="show-labels" type="bool" value="true"/>
                |      <property name="flat-buttons" type="bool" value="true"/>
                |    </property>
                |    <property name="plugin-8" type="string" value="separator">
                |      <property name="expand" type="bool" value="true"/>
                |      <property name="style" type="uint" value="0"/>
                |    </property>
                |    <property name="plugin-9" type="string" value="clock">
                |      <property name="digital-layout" type="uint" value="3"/>
                |      <property name="digital-time-format" type="string" value="%H:%M  %d/%m"/>
                |    </property>
                |    <property name="plugin-10" type="string" value="actions"/>
                |  </property>
                |</channel>
                """.trimMargin() + "\n"
            )
            val termDir = File(xfceRoot, "terminal").apply { mkdirs() }
            File(termDir, "terminalrc").writeText(
                "[Configuration]\n" +
                    "ColorBackground=#0A0A0A\n" +
                    "ColorForeground=#F2F2F7\n" +
                    "FontName=DejaVu Sans Mono 11\n" +
                    "MiscMenubarDefault=FALSE\n" +
                    "ScrollingBar=TERMINAL_SCROLLBAR_NONE\n"
            )
            xfceMarker.writeText("1")
        }
    }

    private fun writePanelLauncher(
        panelDir: File,
        pluginId: Int,
        desktopFileName: String,
        name: String,
        execPath: String,
        icon: String,
    ) {
        val dir = File(panelDir, "launcher-$pluginId").apply { mkdirs() }
        writeTextIfChanged(
            File(dir, desktopFileName),
            """
            |[Desktop Entry]
            |Version=1.0
            |Type=Application
            |Name=$name
            |Exec=$execPath
            |Icon=$icon
            |Terminal=false
            |StartupNotify=false
            """.trimMargin() + "\n",
        )
    }

    private fun chromiumFlagsFor(gpuCfg: EffectiveGpuConfig): String {
        val baseFlags = "--no-sandbox --disable-dev-shm-usage --no-first-run --test-type --password-store=basic --user-data-dir=/root/.config/chromium"
        return if (gpuCfg.resolvedMode == GpuDriverMode.TURNIP_ZINK) {
            "--ozone-platform=x11 --use-gl=angle --use-angle=vulkan --enable-features=Vulkan --ignore-gpu-blocklist --disable-gpu-sandbox $baseFlags"
        } else {
            "--disable-gpu --disable-gpu-compositing $baseFlags"
        }
    }

    private fun writeChromiumDefaults(flags: String) {
        val chromiumCfgDir = File(rootfsDir, "etc/chromium.d").apply { mkdirs() }
        writeTextIfChanged(
            File(chromiumCfgDir, "lunixis-proot"),
            "export CHROMIUM_FLAGS=\"\${CHROMIUM_FLAGS:-} $flags\"\n",
        )
    }

    private fun writeDisabledAutostartOverrides() {
        val autostartDir = File(rootfsDir, "root/.config/autostart").apply { mkdirs() }
        val unneededServices = listOf(
            "xfce4-power-manager.desktop",
            "xfce4-screensaver.desktop",
            "light-locker.desktop",
            "xscreensaver.desktop",
            "at-spi-dbus-bus.desktop",
            "nm-applet.desktop",
            "update-notifier.desktop",
        )
        for (name in unneededServices) {
            val file = File(autostartDir, name)
            if (!file.exists()) {
                file.writeText("[Desktop Entry]\nHidden=true\n")
            }
        }
    }

    private fun writeAppLauncher(
        binDir: File,
        scriptName: String,
        binary: String,
        fallbackBinary: String = "",
        extraArgs: String = "",
        useExec: Boolean = false,
        audioEnabled: Boolean = true,
        disableDri3: Boolean = true,
    ) {
        val f = File(binDir, scriptName)
        val argsPart = if (extraArgs.isNotBlank()) " $extraArgs" else ""
        val pulseExport = if (audioEnabled) {
            "export PULSE_SERVER=\"\${PULSE_SERVER:-unix:/tmp/pulse-native}\"\n|"
        } else {
            ""
        }
        val dri3Export = if (disableDri3) {
            "export LIBGL_DRI3_DISABLE=1\n|"
        } else {
            "unset LIBGL_DRI3_DISABLE 2>/dev/null || true\n|"
        }
        val launchLine = if (useExec) {
            """exec "${'$'}TARGET"$argsPart "${'$'}@" >/tmp/$scriptName.log 2>&1"""
        } else {
            """setsid "${'$'}TARGET"$argsPart "${'$'}@" >/tmp/$scriptName.log 2>&1 </dev/null &"""
        }
        val content =
            """
            |#!/bin/sh
            |export DISPLAY="${'$'}{DISPLAY:-:0}"
            |export XDG_RUNTIME_DIR="${'$'}{XDG_RUNTIME_DIR:-/tmp}"
            |${pulseExport}export GTK_THEME="Arc-Dark"
            |export NO_AT_BRIDGE=1
            |export GDK_BACKEND=x11
            |export GSK_RENDERER=cairo
            |${dri3Export}export TZ="${hostTimeZoneId()}"
            |TARGET="$binary"
            |if ! command -v "${'$'}TARGET" >/dev/null 2>&1 && [ -n "$fallbackBinary" ] && command -v "$fallbackBinary" >/dev/null 2>&1; then
            |  TARGET="$fallbackBinary"
            |fi
            |if command -v "${'$'}TARGET" >/dev/null 2>&1; then
            |  $launchLine
            |  exit 0
            |fi
            |echo "Missing binary: ${'$'}TARGET" >&2
            |exit 127
            """.trimMargin() + "\n"
        if (writeTextIfChanged(f, content) || !f.canExecute()) {
            runCatching { Os.chmod(f.absolutePath, 0b111_101_101) }
            f.setExecutable(true, false)
        }
    }

    private fun ensureSymlink(target: File, link: File) {
        if (!target.exists()) return
        ensureRawSymlink(target.absolutePath, link)
    }

    private fun ensureRawSymlink(targetPath: String, link: File) {
        link.parentFile?.mkdirs()
        if (Files.isSymbolicLink(link.toPath()) || link.exists()) {
            link.delete()
        }
        Os.symlink(targetPath, link.absolutePath)
    }

    private fun writeFakeProcFiles() {
        writeIfMissing(File(procFakeDir, "loadavg"), "0.12 0.08 0.05 1/128 100\n")
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val statText = buildString {
            appendLine("cpu  1000 0 500 50000 0 0 0 0 0 0")
            for (core in 0 until cores) {
                appendLine("cpu$core 1000 0 500 50000 0 0 0 0 0 0")
            }
            appendLine("intr 0")
            appendLine("ctxt 10000")
            appendLine("btime 1700000000")
            appendLine("processes 100")
            appendLine("procs_running 1")
            appendLine("procs_blocked 0")
        }
        val statFile = File(procFakeDir, "stat")
        if (!statFile.exists() || runCatching { statFile.readText() }.getOrNull() != statText) {
            statFile.writeText(statText)
        }
        writeIfMissing(File(procFakeDir, "uptime"), "1200.00 4000.00\n")
        writeIfMissing(
            File(procFakeDir, "version"),
            "Linux version 6.2.0-lunixis-proot (lunixis@android) (gcc) #1 SMP PREEMPT\n"
        )
        writeIfMissing(File(procFakeDir, "vmstat"), "nr_free_pages 524288\n")
    }

    private fun writeIfMissing(file: File, content: String) {
        if (!file.exists()) {
            file.writeText(content)
        }
    }

    private fun syncAndroidGroupsToEtcGroup() {
        val etcGroup = File(rootfsDir, "etc/group")
        if (!etcGroup.isFile) return
        val statusText = runCatching { File("/proc/self/status").readText() }.getOrNull() ?: return
        val gids = parseProcessGids(statusText, currentGid = runCatching { Os.getgid() }.getOrNull())
        if (gids.isEmpty()) return
        val merged = mergeMissingGidsIntoEtcGroup(etcGroup.readText(), gids)
        if (merged != null) {
            etcGroup.writeText(merged)
        }
    }

    companion object {
        fun buildDesktopInstallScript(de: DesktopEnvironment, pm: PackageManagerType): String = when (de) {
            DesktopEnvironment.XFCE4 -> ""
            DesktopEnvironment.LXQT -> if (pm == PackageManagerType.APK) {
                "apk update && apk add --no-cache lxqt-desktop openbox qterminal pcmanfm-qt dbus-x11 xsetroot font-dejavu pulseaudio pulseaudio-utils"
            } else {
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                    "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends " +
                    "lxqt-core openbox qterminal pcmanfm-qt dbus-x11 x11-xserver-utils fonts-dejavu-core pulseaudio pulseaudio-utils"
            }
            DesktopEnvironment.OPENBOX -> if (pm == PackageManagerType.APK) {
                "apk update && apk add --no-cache openbox obconf lxterminal tint2 dbus-x11 xsetroot font-dejavu pulseaudio pulseaudio-utils"
            } else {
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                    "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends " +
                    "openbox tint2 lxterminal thunar dbus-x11 x11-xserver-utils fonts-dejavu-core pulseaudio pulseaudio-utils"
            }
            DesktopEnvironment.I3 -> if (pm == PackageManagerType.APK) {
                "apk update && apk add --no-cache i3wm i3status dmenu xfce4-terminal dbus-x11 xsetroot font-dejavu pulseaudio pulseaudio-utils"
            } else {
                "DEBIAN_FRONTEND=noninteractive dpkg --configure -a && apt-get update && " +
                    "DEBIAN_FRONTEND=noninteractive apt-get install -y --fix-broken --no-install-recommends " +
                    "i3 i3status suckless-tools xfce4-terminal dbus-x11 x11-xserver-utils fonts-dejavu-core pulseaudio pulseaudio-utils"
            }
        }

        fun buildDesktopStartScript(de: DesktopEnvironment): String = when (de) {
            DesktopEnvironment.XFCE4 -> "dbus-launch --exit-with-session sh -c \"xsetroot -solid '#0E1117' -cursor_name left_ptr; exec startxfce4\""
            DesktopEnvironment.LXQT -> "dbus-launch --exit-with-session sh -c \"xsetroot -solid '#0E1117' -cursor_name left_ptr; exec startlxqt\""
            DesktopEnvironment.OPENBOX -> "dbus-launch --exit-with-session sh -c \"xsetroot -solid '#0E1117' -cursor_name left_ptr; (tint2 >/tmp/tint2.log 2>&1 &); exec openbox-session\""
            DesktopEnvironment.I3 -> "dbus-launch --exit-with-session sh -c \"xsetroot -solid '#0E1117' -cursor_name left_ptr; exec i3\""
        }

        fun buildCodeServerStartScript(port: Int = 8080): String {
            val safePort = port.coerceIn(1024, 65535)
            return "if ! command -v code-server >/dev/null 2>&1; then " +
                "if ! command -v curl >/dev/null 2>&1; then " +
                "(apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends curl ca-certificates) || " +
                "(apk update && apk add --no-cache curl ca-certificates); fi && " +
                "curl -fsSL https://code-server.dev/install.sh | sh; fi && " +
                "(nohup code-server --bind-addr 127.0.0.1:$safePort --auth none >/tmp/code-server.log 2>&1 </dev/null &) && " +
                "sleep 1 && echo \"code-server ready at http://127.0.0.1:$safePort\""
        }

        fun autostartHookScript(safeMode: Boolean): String = if (!safeMode) {
            "if [ -x /root/.lunixis_autostart.sh ]; then (/root/.lunixis_autostart.sh >/tmp/lunixis-autostart.log 2>&1 &); fi; "
        } else {
            ""
        }

        fun buildHeadlessCommandScript(safeMode: Boolean): String {
            val autostart = autostartHookScript(safeMode)
            return "${autostart}if command -v sshd >/dev/null 2>&1; then mkdir -p /run/sshd && ssh-keygen -A >/dev/null 2>&1 || true; /usr/sbin/sshd -p 2222 >/tmp/lunixis-sshd.log 2>&1 || true; fi; " +
                "while true; do sleep 3600; done"
        }

        fun buildChrootScript(
            rootfs: String,
            sharedTmp: String,
            shmDir: String,
            sdcardDir: String?,
            guestArgs: List<String>,
            envVars: List<String>,
            niceLevel: Int? = null,
            cpuAffinityMask: String? = null,
        ): String {
            val q = RootPrivilegeHelper::shellSingleQuote
            val chrootExecArgs = buildString {
                if (niceLevel != null) {
                    append("nice -n ").append(niceLevel).append(' ')
                }
                append("chroot ").append(q(rootfs)).append(" /usr/bin/env -i")
                for (entry in envVars) {
                    append(' ').append(q(entry))
                }
                for (arg in guestArgs) {
                    append(' ').append(q(arg))
                }
            }
            val safeMask = cpuAffinityMask?.takeIf { it.matches(Regex("[0-9a-fA-F]+")) }
            val runChrootLine = if (safeMask != null) {
                "if command -v taskset >/dev/null 2>&1; then taskset $safeMask $chrootExecArgs; else $chrootExecArgs; fi"
            } else {
                chrootExecArgs
            }
            return buildString {
                appendLine("ROOTFS=${q(rootfs)}")
                appendLine("OWNED_MOUNTS=\"\"")
                appendLine("cleanup() {")
                appendLine("  for p in /proc/[0-9]*/root; do")
                appendLine("    pid=${'$'}{p#/proc/}; pid=${'$'}{pid%/root}")
                appendLine("    [ \"${'$'}pid\" = \"${'$'}${'$'}\" ] && continue")
                appendLine("    r=$(readlink \"${'$'}p\" 2>/dev/null || true)")
                appendLine("    if [ \"${'$'}r\" = \"${'$'}ROOTFS\" ]; then return 0; fi")
                appendLine("  done")
                appendLine("  for rel in ${'$'}OWNED_MOUNTS; do")
                appendLine("    umount -l \"${'$'}ROOTFS/${'$'}rel\" >/dev/null 2>&1 || true")
                appendLine("  done")
                appendLine("}")
                appendLine("trap cleanup EXIT INT TERM")
                appendLine("mkdir -p \"${'$'}ROOTFS/proc\" \"${'$'}ROOTFS/sys\" \"${'$'}ROOTFS/dev/pts\" \"${'$'}ROOTFS/dev/shm\" \"${'$'}ROOTFS/tmp\"")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/proc\"; then mount -t proc proc \"${'$'}ROOTFS/proc\" && OWNED_MOUNTS=\"proc ${'$'}OWNED_MOUNTS\"; fi")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/sys\"; then mount -t sysfs sysfs \"${'$'}ROOTFS/sys\" && OWNED_MOUNTS=\"sys ${'$'}OWNED_MOUNTS\"; fi")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/dev\"; then mount --bind /dev \"${'$'}ROOTFS/dev\" && OWNED_MOUNTS=\"dev ${'$'}OWNED_MOUNTS\"; fi")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/dev/pts\"; then (mount -t devpts devpts \"${'$'}ROOTFS/dev/pts\" -o gid=5,mode=620 || mount --bind /dev/pts \"${'$'}ROOTFS/dev/pts\") && OWNED_MOUNTS=\"dev/pts ${'$'}OWNED_MOUNTS\" || true; fi")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/dev/shm\"; then (mount -t tmpfs -o size=512M,mode=1777 tmpfs \"${'$'}ROOTFS/dev/shm\" || mount --bind ${q(shmDir)} \"${'$'}ROOTFS/dev/shm\") && OWNED_MOUNTS=\"dev/shm ${'$'}OWNED_MOUNTS\"; fi")
                appendLine("if ! mountpoint -q \"${'$'}ROOTFS/tmp\"; then mount --bind ${q(sharedTmp)} \"${'$'}ROOTFS/tmp\" && OWNED_MOUNTS=\"tmp ${'$'}OWNED_MOUNTS\"; fi")
                if (sdcardDir != null) {
                    appendLine("mkdir -p \"${'$'}ROOTFS/mnt/sdcard\"")
                    appendLine("if ! mountpoint -q \"${'$'}ROOTFS/mnt/sdcard\"; then mount --bind ${q(sdcardDir)} \"${'$'}ROOTFS/mnt/sdcard\" && OWNED_MOUNTS=\"mnt/sdcard ${'$'}OWNED_MOUNTS\" || true; fi")
                }
                appendLine("unset LD_PRELOAD LD_LIBRARY_PATH")
                appendLine(runChrootLine)
            }
        }

        private fun hostTimeZoneId(): String =
            runCatching { java.util.TimeZone.getDefault().id }
                .getOrNull()
                ?.takeIf { it.isNotBlank() && !it.contains('"') && !it.contains('\n') }
                ?: "UTC"

        private val KNOWN_ANDROID_GIDS = mapOf(
            1004 to "aid_input",
            1007 to "aid_log",
            1011 to "aid_adb",
            1015 to "aid_sdcard_rw",
            1028 to "aid_sdcard_r",
            1078 to "aid_ext_data_rw",
            1079 to "aid_ext_obb_rw",
            3001 to "aid_net_bt_admin",
            3002 to "aid_net_bt",
            3003 to "aid_inet",
            3006 to "aid_net_bw_stats",
            3009 to "aid_readproc",
            3011 to "aid_uhid",
            9997 to "aid_everybody",
        )

        private val WHITESPACE_REGEX = Regex("\\s+")

        internal fun parseProcessGids(procSelfStatus: String, currentGid: Int? = null): List<Int> {
            val gids = LinkedHashSet<Int>()
            if (currentGid != null && currentGid > 0) {
                gids.add(currentGid)
            }
            for (line in procSelfStatus.lineSequence()) {
                if (line.startsWith("Groups:")) {
                    line.removePrefix("Groups:")
                        .trim()
                        .split(WHITESPACE_REGEX)
                        .mapNotNull { it.toIntOrNull() }
                        .filter { it > 0 }
                        .forEach { gids.add(it) }
                    break
                }
            }
            return gids.toList()
        }

        internal fun mergeMissingGidsIntoEtcGroup(existingContent: String, gids: List<Int>): String? {
            val existingGids = HashSet<Int>()
            val existingNames = HashSet<String>()
            for (line in existingContent.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split(":")
                if (parts.size >= 3) {
                    existingNames.add(parts[0])
                    parts[2].toIntOrNull()?.let { existingGids.add(it) }
                }
            }

            val additions = StringBuilder()
            for (gid in gids) {
                if (gid in existingGids) continue
                var name = KNOWN_ANDROID_GIDS[gid] ?: "aid_gid_$gid"
                if (name in existingNames) {
                    name = "aid_gid_$gid"
                }
                existingGids.add(gid)
                existingNames.add(name)
                additions.append("$name:x:$gid:root\n")
            }

            if (additions.isEmpty()) return null
            val prefix = if (existingContent.isEmpty() || existingContent.endsWith("\n")) {
                existingContent
            } else {
                "$existingContent\n"
            }
            return prefix + additions.toString()
        }
    }
}
