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
