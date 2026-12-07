import CoreBluetooth
import Foundation
import Observation

/// Talks to the saswatch service on the Galaxy Watch over Bluetooth.
///
/// The watch is already connected to the iPhone at the system level (for
/// notifications), so we don't scan: we ask iOS for "connected devices that offer
/// our service" and open our own channel on that link. Like opening a second TCP
/// connection to a host you already have a VPN tunnel to.
///
/// Characteristics (watch's HealthGattService.kt):
///   KEY     read    32-byte encryption key (read once, kept in the Keychain)
///   CONTROL write   0x01 pull next batch · 0x02 + id(u16 LE) ack
///   DATA    notify  frames: id(u16 LE) seq(u16 LE) flags(u8) payload
///   EVENTS  notify  small JSON from the watch: {"op":"playlists"} / {"op":"play","uri":…} / {"op":"data"}
///   PUSH    write   frames to the watch: seq(u16 LE) flags(u8, bit0 last) payload (JSON)
@Observable
final class WatchLink: NSObject {
    static let service = CBUUID(string: "7e1f0000-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let keyChar = CBUUID(string: "7e1f0001-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let controlChar = CBUUID(string: "7e1f0002-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let dataChar = CBUUID(string: "7e1f0003-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let eventsChar = CBUUID(string: "7e1f0004-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let pushChar = CBUUID(string: "7e1f0005-5a5e-4a7c-b5d1-0e2b8c9f4a10")
    static let keyAccount = "watch-e2e-key"
    private static let restoreId = "dev.saswatch.central"
    private static let lastPeripheral = "watch.peripheral"

    enum State: String { case off = "Bluetooth off", searching = "Looking for watch", connecting = "Connecting",
                         ready = "Linked", syncing = "Syncing" }

    // Observed by the UI.
    private(set) var state: State = .off
    private(set) var lastSync: Date? = UserDefaults.standard.object(forKey: "watch.lastSync") as? Date
    private(set) var lastError: String?
    private(set) var receivedSamples = 0
    var hasKey: Bool { Keychain.get(Self.keyAccount) != nil }

    /// Called with each decrypted batch (JSON lines). Return true once it's safely stored.
    var onBatch: ((String) -> Bool)?
    /// Called for each small JSON event from the watch.
    var onEvent: (([String: Any]) -> Void)?
    /// Called when a pull round finished (nothing left on the watch).
    var onSynced: (() -> Void)?

    private var central: CBCentralManager!
    private var watch: CBPeripheral?
    private var chars: [CBUUID: CBCharacteristic] = [:]
    private var frames: [UInt16: Data] = [:]
    private var batchId: UInt16?
    private var pushQueue: [Data] = []
    private var retryTimer: Timer?
    /// Fires if the watch goes quiet mid-sync, so the screen never sits on "Syncing" forever.
    private var syncWatchdog: Timer?

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main,
                                   options: [CBCentralManagerOptionRestoreIdentifierKey: Self.restoreId])
    }

    /// Start a pull round now (no-op if not linked).
    func sync() {
        guard state == .ready || state == .syncing, chars[Self.controlChar] != nil else {
            reconnect(); return
        }
        state = .syncing
        kickWatchdog()
        write(Self.controlChar, Data([0x01]))
    }

    private func kickWatchdog() {
        syncWatchdog?.invalidate()
        syncWatchdog = Timer.scheduledTimer(withTimeInterval: 30, repeats: false) { [weak self] _ in
            guard let self, self.state == .syncing else { return }
            self.frames.removeAll(); self.batchId = nil
            self.fail("Watch stopped answering mid-sync, will retry")
        }
    }

    /// Send a JSON message to the watch (e.g. the playlist list), split into frames.
    func push(_ obj: Any) {
        guard let p = watch, let c = chars[Self.pushChar],
              let json = try? JSONSerialization.data(withJSONObject: obj) else { return }
        let room = max(20, p.maximumWriteValueLength(for: .withResponse) - 3)
        var seq: UInt16 = 0
        var i = 0
        repeat {
            let part = json.subdata(in: i..<min(i + room, json.count))
            i += part.count
            var f = Data([UInt8(seq & 0xFF), UInt8(seq >> 8), i >= json.count ? 1 : 0])
            f.append(part)
            pushQueue.append(f)
            seq &+= 1
        } while i < json.count
        if pushQueue.count == Int(seq) { p.writeValue(pushQueue.removeFirst(), for: c, type: .withResponse) }
    }

    func forgetKey() { Keychain.set(Self.keyAccount, nil) }

    // MARK: connection

    private func reconnect() {
        guard central.state == .poweredOn else { state = .off; return }
        if let w = watch, w.state == .connected { discover(w); return }
        // 1) The watch is usually already connected at the system level.
        let connected = central.retrieveConnectedPeripherals(withServices: [Self.service])
        // 2) Or one we saw before.
        let known: [CBPeripheral] = (UserDefaults.standard.string(forKey: Self.lastPeripheral))
            .flatMap(UUID.init(uuidString:)).map { central.retrievePeripherals(withIdentifiers: [$0]) } ?? []
        if let p = connected.first ?? known.first {
            attach(p)
        } else {
            state = .searching
            central.scanForPeripherals(withServices: [Self.service])
            scheduleRetry()
        }
    }

    private func attach(_ p: CBPeripheral) {
        central.stopScan()
        watch = p
        p.delegate = self
        UserDefaults.standard.set(p.identifier.uuidString, forKey: Self.lastPeripheral)
        state = .connecting
        if p.state == .connected { discover(p) } else { central.connect(p) }
    }

    private func discover(_ p: CBPeripheral) {
        if p.services?.contains(where: { $0.uuid == Self.service }) == true, chars.count >= 3 {
            state = .ready; return
        }
        p.discoverServices([Self.service])
    }

    private func scheduleRetry() {
        retryTimer?.invalidate()
        retryTimer = Timer.scheduledTimer(withTimeInterval: 30, repeats: false) { [weak self] _ in self?.reconnect() }
    }

    private func write(_ uuid: CBUUID, _ data: Data) {
        guard let p = watch, let c = chars[uuid] else { return }
        p.writeValue(data, for: c, type: .withResponse)
    }

    private func fail(_ msg: String) {
        lastError = msg
        if state == .syncing { state = .ready }
    }

    // MARK: batches

    private func handleFrame(_ v: Data) {
        guard v.count >= 5 else { return }
        kickWatchdog()
        let id = UInt16(v[0]) | UInt16(v[1]) << 8
        let seq = UInt16(v[2]) | UInt16(v[3]) << 8
        let flags = v[4]
        if flags & 0x02 != 0 { // nothing (more) to send
            frames.removeAll(); batchId = nil
            finishRound()
            return
        }
        if batchId != id { frames.removeAll(); batchId = id }
        frames[seq] = v.subdata(in: 5..<v.count)
        guard flags & 0x01 != 0 else { return }
        // Last frame: join in order. A gap means a lost frame; drop and re-pull (the
        // watch keeps unacked data and resends after its 60 s lease).
        let count = Int(seq) + 1
        guard frames.count == count else {
            frames.removeAll(); batchId = nil
            fail("Lost part of a batch, will retry"); return
        }
        var all = Data()
        for i in 0..<count { all.append(frames[UInt16(i)]!) }
        frames.removeAll(); batchId = nil
        guard let key = Keychain.get(Self.keyAccount), let sealed = String(data: all, encoding: .utf8) else {
            fail("No key yet"); return
        }
        do {
            let text = try SealedBox.open(sealed, key: key)
            let lines = text.split(whereSeparator: \.isNewline).count
            if onBatch?(text) == true {
                receivedSamples += lines
                write(Self.controlChar, Data([0x02, UInt8(id & 0xFF), UInt8(id >> 8)]))
                write(Self.controlChar, Data([0x01])) // next batch
            } else {
                fail("Couldn't store a batch")
            }
        } catch {
            fail("Couldn't decrypt a batch (\(error)). Wrong key?")
        }
    }

    private func finishRound() {
        syncWatchdog?.invalidate()
        state = .ready
        lastSync = .now
        lastError = nil
        UserDefaults.standard.set(lastSync, forKey: "watch.lastSync")
        onSynced?()
    }
}

extension WatchLink: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        if c.state == .poweredOn { reconnect() } else { state = .off; chars.removeAll() }
    }

    func centralManager(_ c: CBCentralManager, willRestoreState dict: [String: Any]) {
        // iOS relaunched us in the background for a Bluetooth event: pick the watch back up.
        if let p = (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral])?.first {
            watch = p; p.delegate = self
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        attach(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) { discover(p) }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        fail("Connect failed: \(error?.localizedDescription ?? "?")"); scheduleRetry()
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        chars.removeAll(); pushQueue.removeAll(); frames.removeAll(); batchId = nil
        state = .connecting
        c.connect(p) // pending connect: iOS completes it whenever the watch is back in range
    }
}

extension WatchLink: CBPeripheralDelegate {
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == Self.service }) else {
            fail("Watch app not running or too old"); scheduleRetry(); return
        }
        p.discoverCharacteristics(nil, for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        for c in s.characteristics ?? [] { chars[c.uuid] = c }
        if let d = chars[Self.dataChar] { p.setNotifyValue(true, for: d) }
        if let e = chars[Self.eventsChar] { p.setNotifyValue(true, for: e) }
        if !hasKey, let k = chars[Self.keyChar] { p.readValue(for: k) } // triggers pairing check if needed
        state = .ready
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        if c.uuid == Self.dataChar, c.isNotifying, hasKey { sync() }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        if let error { fail(error.localizedDescription); return }
        guard let v = c.value else { return }
        switch c.uuid {
        case Self.keyChar:
            if v.count == 32 {
                Keychain.set(Self.keyAccount, v)
                if chars[Self.dataChar]?.isNotifying == true { sync() }
            }
        case Self.dataChar:
            handleFrame(v)
        case Self.eventsChar:
            if let o = try? JSONSerialization.jsonObject(with: v) as? [String: Any] {
                if o["op"] as? String == "data" { sync() } else { onEvent?(o) }
            }
        default: break
        }
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        if let error { fail("Write failed: \(error.localizedDescription)") }
        if c.uuid == Self.pushChar {
            if error != nil { pushQueue.removeAll() }
            else if !pushQueue.isEmpty { p.writeValue(pushQueue.removeFirst(), for: c, type: .withResponse) }
        }
    }

    func peripheral(_ p: CBPeripheral, didModifyServices invalidated: [CBService]) {
        chars.removeAll(); discover(p)
    }
}
