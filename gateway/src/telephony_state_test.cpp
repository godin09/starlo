#include "telephony_state.h"
#include <iostream>

static int failures = 0;

static void check(bool condition, const char *name)
{
    if (condition) {
        std::cout << "[PASS] " << name << "\n";
    } else {
        std::cerr << "[FAIL] " << name << "\n";
        ++failures;
    }
}

int main()
{
    check(TelephonyState::isHfpUuid("0000111e-0000-1000-8000-00805f9b34fb"), "HFP unit UUID matched");
    check(TelephonyState::isHfpUuid("0000111F-0000-1000-8000-00805F9B34FB"), "HFP AG UUID matched case-insensitively");
    check(!TelephonyState::isHfpUuid("0000110a-0000-1000-8000-00805f9b34fb"), "A2DP Source UUID rejected as HFP");

    TelephonyState state;
    state.setServiceAvailable(true);
    check(state.currentAudioMode() == "phone", "Defaults to phone audio mode without mic");
    check(!state.setAudioMode("handsfree"), "Rejects handsfree mode when no USB mic present");
    check(state.currentAudioMode() == "phone", "Stays in phone mode after rejected handsfree switch");

    state.setMicAvailable(true);
    check(state.setAudioMode("handsfree"), "Allows handsfree mode when USB mic is connected");
    state.setMicAvailable(false);
    check(state.currentAudioMode() == "phone", "Falls back to phone mode when USB mic disconnects");

    // Incoming -> answered -> 42s call
    state.onCallAdded("/hfp/call1", "+919800000001", "", "incoming", 1000);
    state.onCallStateChanged("/hfp/call1", "active", 5000);
    auto activeSnap = state.snapshot(15000);
    check(activeSnap.value("has_active_call").toBool(), "Active call exposed in snapshot");
    check(activeSnap.value("active_call").toObject().value("duration_s").toInteger() == 10, "Live call duration computed");
    state.onCallRemoved("/hfp/call1", 47000);

    // Incoming -> locally rejected
    state.onCallAdded("/hfp/call2", "   ", "", "incoming", 50000);
    state.markLocallyRejected("/hfp/call2");
    state.onCallRemoved("/hfp/call2", 52000);

    // Incoming -> missed
    state.onCallAdded("/hfp/call3", "+919800000003", "Caller 3", "incoming", 60000);
    state.onCallRemoved("/hfp/call3", 75000);

    auto snap = state.snapshot(80000);
    check(!snap.value("has_active_call").toBool(), "No active call after removals");
    auto log = snap.value("recent_calls").toArray();
    check(log.size() == 3, "Three calls recorded in session log");
    check(log.at(0).toObject().value("outcome").toString() == "missed", "Newest call is missed");
    check(log.at(1).toObject().value("outcome").toString() == "rejected", "Second call is rejected");
    check(log.at(1).toObject().value("number").toString() == "Unknown", "Blank caller ID normalized to Unknown");
    check(log.at(2).toObject().value("outcome").toString() == "answered" &&
          log.at(2).toObject().value("duration_s").toInteger() == 42, "Answered call logged with 42s duration");

    // Cap at 20 entries
    for (int i = 0; i < 25; ++i) {
        const QString p = QString("/hfp/cap_%1").arg(i);
        state.onCallAdded(p, QString::number(i), "", "incoming", 100000 + i * 1000);
        state.onCallRemoved(p, 100500 + i * 1000);
    }
    check(state.snapshot(200000).value("recent_calls").toArray().size() == TelephonyState::kMaxRecentCalls,
          "Session call log capped at 20 entries");

    std::cout << "[TEST] Total failures: " << failures << "\n";
    return failures == 0 ? 0 : 1;
}
