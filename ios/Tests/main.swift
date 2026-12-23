import Foundation

let wire = Data([1,48,1,0,12,0,241,83,101,210,4,0,0,255,255,255,255])
let now = Date(timeIntervalSince1970: 1700000000)
let frame = BridgeProtocol.decode(wire)!
precondition(frame.opcode == BridgeProtocol.Opcode.healthSync.rawValue && frame.sequence == 1)
let sample = ActivitySnapshot(payload: frame.payload, now: now)!
precondition(sample.date == now && sample.steps == 1234 && sample.metres == nil)
precondition(ActivitySnapshot(payload: Data(), now: now) == nil)
precondition(ActivitySnapshot(payload: frame.payload, now: now.addingTimeInterval(200000)) == nil)
print("Fitness wire checks passed")

let history = ActivitySnapshot.merging(sample, into: [sample])
precondition(history == [sample])
let saved = try JSONEncoder().encode(history)
let restored = try JSONDecoder().decode([ActivitySnapshot].self, from: saved)
precondition(restored == history)
let pong = BridgeProtocol.encodePong(sequence: 9, batteryPercent: 75, isCharging: false, flags: [.messages, .healthSync])
precondition(BridgeProtocol.decode(pong)?.payload == Data([75,0,1,18,0,0,0]))
precondition(BridgeProtocol.decode(wire + Data([1])) == nil)
