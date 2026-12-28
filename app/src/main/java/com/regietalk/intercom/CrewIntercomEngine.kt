package com.regietalk.intercom

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Local-network intercom prototype: one room host, up to five connected crew phones. */
class CrewIntercomEngine(
    context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onStatus(message: String)
        fun onRoomsChanged(rooms: List<FoundRoom>)
        fun onPeersChanged(peers: List<CrewPeer>)
        fun onSpeakerChanged(speakerId: String?, targetId: String?)
        fun onConnected(sessionName: String, localId: String, isHost: Boolean)
        fun onPermissionNeeded()
    }

    data class FoundRoom(
        val serviceName: String,
        val sessionName: String,
        val hostName: String,
        val address: java.net.InetAddress,
        val port: Int
    )

    data class CrewPeer(val id: String, val name: String, val isDirector: Boolean)

    companion object {
        private const val SERVICE_TYPE = "_regietalk._tcp."
        private const val MAX_PARTICIPANTS = 6
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_BYTES = 640 // 20 ms, mono PCM16 at 16 kHz
        private const val MAX_AUDIO_FRAME_BYTES = 4096
        private const val DIRECTOR_ID = "director"
        private const val TARGET_ALL = "*"

        private const val MSG_HELLO = 1
        private const val MSG_WELCOME = 2
        private const val MSG_ROSTER = 3
        private const val MSG_REQUEST_TALK = 4
        private const val MSG_RELEASE_TALK = 5
        private const val MSG_TALKER = 6
        private const val MSG_AUDIO = 7
        private const val MSG_GRANTED = 8
        private const val MSG_DENIED = 9
        private const val MSG_ERROR = 10
        private const val MSG_BYE = 11
    }

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val peers = CopyOnWriteArrayList<PeerConnection>()
    private val remoteSlots = AtomicInteger(0)
    private val roomLock = Any()
    private val talkLock = Any()
    private val clientWriteLock = Any()
    private val playbackLock = Any()

    @Volatile private var hostMode = false
    @Volatile private var inSession = false
    @Volatile private var localName = ""
    @Volatile private var localId = DIRECTOR_ID
    @Volatile private var sessionName = ""
    @Volatile private var activeSpeakerId: String? = null
    @Volatile private var activeTargetId: String? = null
    @Volatile private var talkPressed = false
    @Volatile private var captureActive = false

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var clientInput: DataInputStream? = null
    private var clientOutput: DataOutputStream? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var captureThread: Thread? = null
    private var savedAudioMode = AudioManager.MODE_NORMAL
    private var savedSpeakerphone = false
    private var audioRouteConfigured = false
    private val foundRooms = LinkedHashMap<String, FoundRoom>()

    private fun post(block: () -> Unit) {
        mainHandler.post { block() }
    }

    private fun status(message: String) = post { listener.onStatus(message) }

    fun hostSession(displayName: String, requestedSessionName: String) {
        if (inSession) {
            status("Tu es déjà dans une régie")
            return
        }
        localName = displayName.trim().ifBlank { "Régie" }.take(40)
        sessionName = requestedSessionName.trim().ifBlank { "Régie locale" }.take(48)
        localId = DIRECTOR_ID
        hostMode = true

        try {
            val server = ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress(0))
            serverSocket = server
            inSession = true
            publishRoster()
            registerRoom(server.localPort)
            Thread({ acceptLoop(server) }, "regietalk-accept").start()
            post { listener.onConnected(sessionName, localId, true) }
            status("Régie créée. Connecte les autres téléphones au même réseau local.")
        } catch (error: Exception) {
            inSession = false
            hostMode = false
            status("Impossible de créer la régie : ${error.localizedMessage ?: "erreur réseau"}")
        }
    }

    private fun registerRoom(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "RegieTalk-${UUID.randomUUID().toString().take(7)}"
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("session", sessionName.take(48).toByteArray(Charsets.UTF_8))
            setAttribute("host", localName.take(40).toByteArray(Charsets.UTF_8))
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                status("Régie locale prête; découverte automatique indisponible sur ce réseau.")
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                status("Régie « $sessionName » visible sur le réseau local.")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
        }
        registrationListener = registration
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }
            .onFailure { status("Découverte automatique indisponible; vérifie le réseau local.") }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            try {
                val socket = server.accept()
                socket.tcpNoDelay = true
                val hasSlot = remoteSlots.incrementAndGet() <= MAX_PARTICIPANTS - 1
                if (!hasSlot) {
                    remoteSlots.decrementAndGet()
                    runCatching {
                        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                        output.writeByte(MSG_ERROR)
                        output.writeUTF("Cette régie accepte au maximum six personnes.")
                        output.flush()
                    }
                    runCatching { socket.close() }
                } else {
                    Thread({
                        try {
                            handleNewPeer(socket)
                        } finally {
                            remoteSlots.decrementAndGet()
                        }
                    }, "regietalk-peer").start()
                }
            } catch (_: IOException) {
                if (!server.isClosed) status("Connexion locale interrompue")
                break
            }
        }
    }

    private fun handleNewPeer(socket: Socket) {
        var connection: PeerConnection? = null
        try {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            socket.soTimeout = 5000
            if (input.readUnsignedByte() != MSG_HELLO) throw IOException("Message d’accueil invalide")
            val name = input.readUTF().trim().ifBlank { "Caméra" }.take(40)
            socket.soTimeout = 0
            val id = "cam-" + UUID.randomUUID().toString().take(8)
            connection = PeerConnection(id, name, socket, input, output)
            peers.add(connection)
            connection.send(MSG_WELCOME) { out ->
                out.writeUTF(id)
                out.writeUTF(sessionName)
            }
            publishRoster()
            status("$name a rejoint la régie (${peers.size + 1}/$MAX_PARTICIPANTS)")
            readHostMessages(connection)
        } catch (error: Exception) {
            if (error !is EOFException && !socket.isClosed) {
                status("Connexion interrompue : ${error.localizedMessage ?: "erreur"}")
            }
        } finally {
            if (connection != null) removePeer(connection)
            runCatching { socket.close() }
        }
    }

    private fun readHostMessages(peer: PeerConnection) {
        while (!peer.socket.isClosed) {
            when (peer.input.readUnsignedByte()) {
                MSG_REQUEST_TALK -> requestFloor(peer, peer.input.readUTF().take(80))
                MSG_RELEASE_TALK -> releaseFloor(peer.id)
                MSG_AUDIO -> {
                    val length = peer.input.readInt()
                    if (length !in 1..MAX_AUDIO_FRAME_BYTES) throw IOException("Trame audio invalide")
                    val frame = ByteArray(length)
                    peer.input.readFully(frame)
                    if (activeSpeakerId == peer.id) forwardAudio(frame, peer.id)
                }
                MSG_BYE -> return
                else -> throw IOException("Commande non reconnue")
            }
        }
    }

    private fun requestFloor(peer: PeerConnection, targetId: String) {
        val validTarget = targetId == TARGET_ALL || targetId == DIRECTOR_ID || peers.any { it.id == targetId }
        if (!validTarget) {
            peer.send(MSG_DENIED) { it.writeUTF("Destinataire introuvable") }
            return
        }
        val granted = synchronized(talkLock) {
            if (activeSpeakerId == null) {
                activeSpeakerId = peer.id
                activeTargetId = targetId
                true
            } else false
        }
        if (granted) {
            peer.send(MSG_GRANTED)
            publishSpeaker()
        } else {
            peer.send(MSG_DENIED) { it.writeUTF("Canal occupé — attends la fin de la prise de parole") }
        }
    }

    private fun releaseFloor(speakerId: String) {
        val released = synchronized(talkLock) {
            if (activeSpeakerId == speakerId) {
                activeSpeakerId = null
                activeTargetId = null
                true
            } else false
        }
        if (released) publishSpeaker()
    }

    private fun forwardAudio(frame: ByteArray, senderId: String) {
        val target = synchronized(talkLock) {
            if (activeSpeakerId != senderId) return
            activeTargetId ?: TARGET_ALL
        }
        if (target == TARGET_ALL || target == DIRECTOR_ID) playIncomingAudio(frame)
        for (peer in peers) {
            if (peer.id != senderId && (target == TARGET_ALL || peer.id == target)) {
                peer.sendAudio(frame)
            }
        }
    }

    private fun publishRoster() {
        val roster = ArrayList<CrewPeer>(peers.size + 1)
        roster.add(CrewPeer(DIRECTOR_ID, localName.ifBlank { "Régie" }, true))
        peers.forEach { roster.add(CrewPeer(it.id, it.name, false)) }
        post { listener.onPeersChanged(roster) }
        if (hostMode) {
            for (peer in peers) peer.send(MSG_ROSTER) { out ->
                out.writeInt(roster.size)
                roster.forEach {
                    out.writeUTF(it.id)
                    out.writeUTF(it.name)
                    out.writeBoolean(it.isDirector)
                }
            }
        }
    }

    private fun publishSpeaker() {
        val speaker = activeSpeakerId
        val target = activeTargetId
        post { listener.onSpeakerChanged(speaker, target) }
        if (hostMode) {
            for (peer in peers) peer.send(MSG_TALKER) { out ->
                out.writeUTF(speaker ?: "")
                out.writeUTF(target ?: "")
            }
        }
    }

    private fun removePeer(peer: PeerConnection) {
        peers.remove(peer)
        releaseFloor(peer.id)
        publishRoster()
        status("${peer.name} a quitté la régie")
    }

    fun startDiscovery() {
        stopDiscovery()
        synchronized(roomLock) { foundRooms.clear() }
        post { listener.onRoomsChanged(emptyList()) }
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = status("Recherche de régies locales…")
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                status("Recherche indisponible. Vérifie que les téléphones sont sur le même Wi-Fi local.")
                stopDiscovery()
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.trimEnd('.').equals(SERVICE_TYPE.trimEnd('.'), ignoreCase = true)) return
                runCatching {
                    nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val attributes = runCatching { info.attributes }.getOrNull().orEmpty()
                            val room = FoundRoom(
                                serviceName = info.serviceName,
                                sessionName = attributes["session"]?.let { String(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() } ?: "Régie locale",
                                hostName = attributes["host"]?.let { String(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() } ?: "Régie",
                                address = info.host,
                                port = info.port
                            )
                            val snapshot = synchronized(roomLock) {
                                foundRooms[room.serviceName] = room
                                foundRooms.values.toList()
                            }
                            post { listener.onRoomsChanged(snapshot) }
                        }
                    })
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val snapshot = synchronized(roomLock) {
                    foundRooms.remove(serviceInfo.serviceName)
                    foundRooms.values.toList()
                }
                post { listener.onRoomsChanged(snapshot) }
            }
        }
        discoveryListener = discovery
        runCatching { nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery) }
            .onFailure { status("Impossible de rechercher les régies sur ce réseau") }
    }

    private fun stopDiscovery() {
        val current = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsdManager.stopServiceDiscovery(current) }
    }

    fun joinRoom(room: FoundRoom, displayName: String) {
        if (inSession) {
            status("Quitte d’abord la régie actuelle")
            return
        }
        localName = displayName.trim().ifBlank { "Caméra" }.take(40)
        hostMode = false
        status("Connexion à « ${room.sessionName} »…")
        stopDiscovery()
        Thread({
            try {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(room.address, room.port), 6000)
                clientSocket = socket
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                clientInput = input
                clientOutput = output
                synchronized(clientWriteLock) {
                    output.writeByte(MSG_HELLO)
                    output.writeUTF(localName)
                    output.flush()
                }
                inSession = true
                readClientMessages(input)
            } catch (error: Exception) {
                inSession = false
                status("Connexion impossible : ${error.localizedMessage ?: "vérifie le réseau local"}")
            } finally {
                if (!hostMode) resetClientSocket()
            }
        }, "regietalk-connect").start()
    }

    private fun readClientMessages(input: DataInputStream) {
        while (inSession) {
            when (input.readUnsignedByte()) {
                MSG_WELCOME -> {
                    localId = input.readUTF()
                    sessionName = input.readUTF()
                    post { listener.onConnected(sessionName, localId, false) }
                    status("Connecté à « $sessionName » — écoute active")
                }
                MSG_ROSTER -> {
                    val count = input.readInt().coerceIn(0, MAX_PARTICIPANTS)
                    val roster = ArrayList<CrewPeer>(count)
                    repeat(count) {
                        roster.add(CrewPeer(input.readUTF(), input.readUTF(), input.readBoolean()))
                    }
                    post { listener.onPeersChanged(roster) }
                }
                MSG_TALKER -> {
                    val speaker = input.readUTF().takeIf { it.isNotBlank() }
                    val target = input.readUTF().takeIf { it.isNotBlank() }
                    post { listener.onSpeakerChanged(speaker, target) }
                }
                MSG_GRANTED -> {
                    if (talkPressed) startCapture() else sendClientMessage(MSG_RELEASE_TALK)
                }
                MSG_DENIED -> {
                    val reason = input.readUTF()
                    talkPressed = false
                    stopCapture()
                    status(reason)
                }
                MSG_AUDIO -> {
                    val length = input.readInt()
                    if (length !in 1..MAX_AUDIO_FRAME_BYTES) throw IOException("Trame audio invalide")
                    val frame = ByteArray(length)
                    input.readFully(frame)
                    playIncomingAudio(frame)
                }
                MSG_ERROR -> {
                    val message = input.readUTF()
                    status(message)
                    throw IOException(message)
                }
                else -> throw IOException("Message de régie non reconnu")
            }
        }
    }

    fun startTalking(targetId: String) {
        if (!inSession) {
            status("Rejoins ou crée une régie avant de parler")
            return
        }
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            post { listener.onPermissionNeeded() }
            return
        }
        if (talkPressed) return
        talkPressed = true
        val safeTarget = targetId.ifBlank { TARGET_ALL }.take(80)
        if (hostMode) {
            val granted = synchronized(talkLock) {
                if (activeSpeakerId == null) {
                    activeSpeakerId = localId
                    activeTargetId = safeTarget
                    true
                } else false
            }
            if (granted) {
                publishSpeaker()
                startCapture()
            } else {
                talkPressed = false
                status("Canal occupé — attends la fin de la prise de parole")
            }
        } else {
            sendClientMessage(MSG_REQUEST_TALK, safeTarget)
        }
    }

    fun stopTalking() {
        val wasPressed = talkPressed
        talkPressed = false
        stopCapture()
        if (!wasPressed) return
        if (hostMode) releaseFloor(localId) else sendClientMessage(MSG_RELEASE_TALK)
    }

    private fun sendClientMessage(type: Int, text: String? = null) {
        val output = clientOutput ?: return
        runCatching {
            synchronized(clientWriteLock) {
                output.writeByte(type)
                if (text != null) output.writeUTF(text)
                output.flush()
            }
        }.onFailure { status("Connexion perdue") }
    }

    private fun sendClientAudio(frame: ByteArray) {
        val output = clientOutput ?: return
        runCatching {
            synchronized(clientWriteLock) {
                output.writeByte(MSG_AUDIO)
                output.writeInt(frame.size)
                output.write(frame)
                output.flush()
            }
        }.onFailure { status("Audio interrompu — vérifie le réseau") }
    }

    @Suppress("DEPRECATION")
    private fun configureCommunicationAudio() {
        if (audioRouteConfigured) return
        runCatching {
            savedAudioMode = audioManager.mode
            savedSpeakerphone = audioManager.isSpeakerphoneOn
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            val hasHeadset = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
                device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            audioManager.isSpeakerphoneOn = !hasHeadset
            audioRouteConfigured = true
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreCommunicationAudio() {
        if (!audioRouteConfigured) return
        runCatching {
            audioManager.isSpeakerphoneOn = savedSpeakerphone
            audioManager.mode = savedAudioMode
        }
        audioRouteConfigured = false
    }

    private fun startCapture() {
        if (!talkPressed || captureActive) return
        configureCommunicationAudio()
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            talkPressed = false
            post { listener.onPermissionNeeded() }
            return
        }
        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 4)
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuffer)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw IllegalStateException("Microphone indisponible")
            }
            audioRecord = record
            record.startRecording()
            captureActive = true
            captureThread = Thread({
                val frame = ByteArray(FRAME_BYTES)
                try {
                    while (captureActive && talkPressed) {
                        val read = record.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                        if (read < 0) break
                        if (read >= 2 && captureActive && talkPressed) {
                            val safeLength = if (read % 2 == 0) read else read - 1
                            val packet = frame.copyOf(safeLength)
                            if (hostMode) forwardAudio(packet, localId) else sendClientAudio(packet)
                        }
                    }
                } catch (_: Exception) {
                    if (captureActive) status("Erreur de capture audio")
                }
            }, "regietalk-mic").also { it.start() }
        } catch (error: Exception) {
            talkPressed = false
            captureActive = false
            status("Impossible d’activer le micro : ${error.localizedMessage ?: "vérifie l’autorisation"}")
            if (hostMode) releaseFloor(localId) else sendClientMessage(MSG_RELEASE_TALK)
        }
    }

    private fun stopCapture() {
        captureActive = false
        val record = audioRecord
        audioRecord = null
        if (record != null) {
            runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
            runCatching { record.release() }
        }
        captureThread = null
    }

    private fun playIncomingAudio(frame: ByteArray) {
        configureCommunicationAudio()
        synchronized(playbackLock) {
            try {
                var track = audioTrack
                if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                    val minBuffer = AudioTrack.getMinBufferSize(
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(FRAME_BYTES * 8)
                    val format = AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                    val attributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    track = AudioTrack.Builder()
                        .setAudioAttributes(attributes)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(minBuffer)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    track.play()
                    audioTrack = track
                }
                track.write(frame, 0, frame.size, AudioTrack.WRITE_BLOCKING)
            } catch (_: Exception) {
                status("Lecture audio impossible")
            }
        }
    }

    fun leaveSession() {
        stopTalking()
        inSession = false
        stopDiscovery()
        val registration = registrationListener
        registrationListener = null
        if (registration != null) runCatching { nsdManager.unregisterService(registration) }
        val server = serverSocket
        serverSocket = null
        runCatching { server?.close() }
        peers.toList().forEach { runCatching { it.socket.close() } }
        peers.clear()
        resetClientSocket()
        hostMode = false
        synchronized(talkLock) {
            activeSpeakerId = null
            activeTargetId = null
        }
        publishSpeaker()
        publishRoster()
        synchronized(playbackLock) {
            runCatching { audioTrack?.pause() }
            runCatching { audioTrack?.flush() }
            runCatching { audioTrack?.release() }
            audioTrack = null
        }
        restoreCommunicationAudio()
        status("Déconnecté — aucune communication téléphonique utilisée")
    }

    private fun resetClientSocket() {
        inSession = false
        val socket = clientSocket
        clientSocket = null
        clientInput = null
        clientOutput = null
        runCatching { socket?.close() }
    }

    private inner class PeerConnection(
        val id: String,
        val name: String,
        val socket: Socket,
        val input: DataInputStream,
        private val output: DataOutputStream
    ) {
        private val outputLock = Any()

        fun send(type: Int, body: (DataOutputStream) -> Unit = {}) {
            synchronized(outputLock) {
                output.writeByte(type)
                body(output)
                output.flush()
            }
        }

        fun sendAudio(frame: ByteArray) {
            send(MSG_AUDIO) { out ->
                out.writeInt(frame.size)
                out.write(frame)
            }
        }
    }
}
