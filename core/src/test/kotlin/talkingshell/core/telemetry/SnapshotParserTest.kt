package talkingshell.core.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnapshotParserTest {

    private val raw = """
        ###HOSTNAME
        web-01
        ###OS
        NAME="Ubuntu"
        PRETTY_NAME="Ubuntu 24.04.1 LTS"
        ###UNAME
        Linux 6.8.0-45-generic x86_64
        ###CPUINFO
        model name	: Intel(R) Xeon(R) Platinum 8255C CPU @ 2.50GHz
        ###NPROC
        4
        ###LOAD
        0.42 0.31 0.25 2/187 43921
        ###UPTIME
        123456.78 987654.32
        ###MEM
        MemTotal:       16268176 kB
        MemFree:         1012345 kB
        MemAvailable:    9123456 kB
        Cached:          4210000 kB
        SwapTotal:       2097148 kB
        SwapFree:        2097148 kB
        ###DF
        Filesystem     1024-blocks     Used Available Capacity Mounted on
        /dev/vda1        103080896 41232328  56621712      43% /
        /dev/vda15         106832    6184    100648       6% /boot/efi
        tmpfs              8134088        0   8134088       0% /dev/shm
        ###TOP
           812  12.3  4.5 nginx
          1042   3.1  1.2 postgres
        ###NET
        Inter-|   Receive                                                |  Transmit
         face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets
          eth0: 123456789  1000 0 0 0 0 0 0 987654321 900 0 0 0 0 0 0
        ###SS
        State  Recv-Q Send-Q Local Address:Port  Peer Address:Port
        LISTEN 0      128    0.0.0.0:22         0.0.0.0:*
        LISTEN 0      128    0.0.0.0:80         0.0.0.0:*
        ###FAILED
        nginx.service loaded failed failed A high performance web server
        ###DOCKER
        lf_redis|redis:7-alpine|Up 14 hours (healthy)|6379/tcp|redis
        lf_web|docker.langfuse.com/langfuse/langfuse:4|Up 14 hours|127.0.0.1:3100->3000/tcp|langfuse-web
        ###LAST
        root  pts/0  10.0.0.1  Mon Dec  7 10:00   still logged in
        ###SSHFAIL
        17
    """.trimIndent()

    private val snapshot = SnapshotParser.parse(raw, sampledAtMillis = 1_000L, latencyMillis = 42)

    @Test
    fun `host section is parsed`() {
        assertEquals("web-01", snapshot.host.hostname)
        assertEquals("Ubuntu 24.04.1 LTS", snapshot.host.os)
        assertEquals("6.8.0-45-generic", snapshot.host.kernel)
        assertEquals("x86_64", snapshot.host.arch)
        assertEquals(4, snapshot.host.cores)
        assertTrue(snapshot.host.cpuModel.contains("Xeon"))
    }

    @Test
    fun `load and uptime are parsed`() {
        assertEquals(0.42, snapshot.load.one)
        assertEquals(0.31, snapshot.load.five)
        assertEquals(0.25, snapshot.load.fifteen)
        assertEquals(2, snapshot.load.runningTasks)
        assertEquals(187, snapshot.load.totalTasks)
        assertEquals(123456L, snapshot.load.uptimeSeconds)
    }

    @Test
    fun `memory usage derives from total and available`() {
        val memory = snapshot.memory
        assertEquals(16268176L, memory.totalKb)
        assertEquals(9123456L, memory.availableKb)
        assertEquals(16268176L - 9123456L, memory.usedKb)
        assertEquals(4210000L, memory.cachedKb)
        assertEquals(0L, memory.swapUsedKb)
        assertEquals(43, memory.usedPercent)
    }

    @Test
    fun `disk list skips pseudo filesystems`() {
        assertEquals(2, snapshot.disks.size)
        assertEquals("/", snapshot.disks[0].mount)
        assertEquals(41232328L, snapshot.disks[0].usedKb)
        assertEquals(103080896L, snapshot.disks[0].totalKb)
        // df 的 Capacity 计入保留块，这里按 used/total 计算，允许 1% 误差
        assertTrue(snapshot.disks[0].usedPercent in 39..41)
        assertEquals("/boot/efi", snapshot.disks[1].mount)
    }

    @Test
    fun `mount points with spaces are kept intact`() {
        val spacedRaw = """
            ###DF
            Filesystem     1024-blocks  Used Available Capacity Mounted on
            /dev/disk3s5    103080896 41232328  56621712      43% /Volumes/My Drive
        """.trimIndent()

        val disks = SnapshotParser.parse(spacedRaw, sampledAtMillis = 0L).disks

        assertEquals(1, disks.size)
        assertEquals("/Volumes/My Drive", disks.single().mount)
        assertEquals(41232328L, disks.single().usedKb)
    }

    @Test
    fun `processes are parsed`() {
        assertEquals(2, snapshot.processes.size)
        assertEquals(812, snapshot.processes[0].pid)
        assertEquals(12.3, snapshot.processes[0].cpuPercent)
        assertEquals("nginx", snapshot.processes[0].command)
    }

    @Test
    fun `network counters and listening ports are parsed`() {
        val eth0 = snapshot.network.interfaces.single()
        assertEquals("eth0", eth0.name)
        assertEquals(123456789L, eth0.rxBytes)
        assertEquals(987654321L, eth0.txBytes)
        assertEquals(listOf("22", "80"), snapshot.network.listeningPorts)
    }

    @Test
    fun `services and ssh failures are parsed`() {
        assertEquals(listOf("nginx.service"), snapshot.services.failedUnits)
        assertEquals(2, snapshot.services.containers.size)
        assertEquals("lf_redis", snapshot.services.containers[0].name)
        assertEquals("redis:7-alpine", snapshot.services.containers[0].image)
        assertTrue(snapshot.services.containers[0].healthy)
        assertTrue(snapshot.services.containers[0].running)
        assertEquals("6379/tcp", snapshot.services.containers[0].ports)
        assertEquals("redis", snapshot.services.containers[0].service)
        assertEquals(1, snapshot.services.lastLogins.size)
        assertEquals(17, snapshot.services.sshFailureCount)
    }

    @Test
    fun `missing sections fall back to safe defaults`() {
        val empty = SnapshotParser.parse("", sampledAtMillis = 2L)

        assertEquals(0, empty.host.cores)
        assertEquals(0L, empty.memory.totalKb)
        assertEquals(0, empty.memory.usedPercent)
        assertTrue(empty.disks.isEmpty())
        assertTrue(empty.processes.isEmpty())
        assertEquals(null, empty.latencyMillis)
    }
}
