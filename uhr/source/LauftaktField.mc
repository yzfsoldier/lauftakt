import Toybox.Activity;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.System;
import Toybox.Time;
import Toybox.WatchUi;

// Sendet Tempo, Schrittfrequenz, Puls und weitere Messwerte ans Handy. Es ist immer nur eine Nachricht
// unterwegs: Ist die vorige noch nicht bestätigt, wird die Sekunde übersprungen,
// damit die Bluetooth-Warteschlange nicht überläuft.
class LauftaktField extends WatchUi.SimpleDataField {
    private const PROTOCOL_VERSION = 3;
    private const MISSING = 999999999; // Wert ist gerade nicht verfügbar
    private const ACK_TIMEOUT_MS = 10000;

    private var _seq as Number = 0;
    private var _pendingSeq as Number = 0; // 0 = nichts unterwegs
    private var _pendingSince as Number = 0;
    private var _lastAckMs as Number = -1;
    private var _errors as Number = 0;
    private var _skipped as Number = 0;
    private var _status as String = "--";

    function initialize() {
        SimpleDataField.initialize();
        label = "Lauftakt";
    }

    // Wird vom System einmal pro Sekunde aufgerufen.
    function compute(info as Activity.Info) as Numeric or Duration or String or Null {
        var now = System.getTimer();
        if (_pendingSeq != 0) {
            if (now - _pendingSince < ACK_TIMEOUT_MS) {
                _skipped++;
                return _status;
            }
            _pendingSeq = 0;
            _errors++;
            _status = "TIMEOUT";
        }
        send(info, now);
        return _status;
    }

    function onSent(seq as Number) as Void {
        if (seq != _pendingSeq) {
            return; // verspätete Bestätigung nach Timeout
        }
        _lastAckMs = System.getTimer() - _pendingSince;
        _pendingSeq = 0;
        _status = "OK " + seq;
    }

    function onFailed(seq as Number) as Void {
        if (seq != _pendingSeq) {
            return;
        }
        _pendingSeq = 0;
        _errors++;
        _status = (WatchUi.loadResource(Rez.Strings.Error) as String) + " " + _errors;
    }

    // Reihenfolge der Felder muss zu WatchSample.java in der Android-App passen.
    // Neue Felder nur hinten anhängen, dann verstehen sich verschiedene Versionen.
    private function send(info as Activity.Info, now as Number) as Void {
        var speed = info.currentSpeed;
        var cadence = info.currentCadence;
        var distance = info.elapsedDistance;
        var timerState = info.timerState;
        var heartRate = info.currentHeartRate;
        // Diese beiden kennt nicht jede Uhr.
        var power = (info has :currentPower) ? info.currentPower : null;
        var effect = (info has :trainingEffect) ? info.trainingEffect : null;

        var latitude = MISSING;
        var longitude = MISSING;
        var location = info.currentLocation;
        if (location != null) {
            var degrees = location.toDegrees();
            latitude = scaled(degrees[0], 1000000);
            longitude = scaled(degrees[1], 1000000);
        }

        _seq++;
        _pendingSeq = _seq;
        _pendingSince = now;
        var message = [
            PROTOCOL_VERSION,
            _seq,
            now,
            speed != null ? (speed * 1000).toNumber() : -1,  // mm/s
            cadence != null ? cadence : -1,                  // Rohwert der Uhr
            distance != null ? distance.toNumber() : -1,     // m
            timerState != null ? timerState as Number : -1,
            _lastAckMs,
            _errors,
            _skipped,
            heartRate != null ? heartRate : -1,              // Schläge/min
            scaled(info.timerTime, 1),                       // ms ohne Pausen
            scaled(info.altitude, 10),                       // dm
            scaled(info.totalAscent, 1),                     // m
            scaled(info.totalDescent, 1),                    // m
            latitude,                                        // Millionstel Grad
            longitude,
            scaled(info.currentLocationAccuracy as Number?, 1), // 0–4
            scaled(info.calories, 1),                        // kcal
            scaled(power, 1),                                // W
            scaled(effect, 10)                               // Zehntel
        ] as Array<Communications.TransmitType>;

        try {
            Communications.transmit(message, null, new SendListener(self, _seq));
        } catch (e) {
            onFailed(_seq);
        }
    }

    // Kommazahlen als ganze Zahl übertragen; das ist kürzer und eindeutig.
    private function scaled(value as Numeric?, factor as Number) as Number {
        return value != null ? (value * factor).toNumber() : MISSING;
    }
}

class SendListener extends Communications.ConnectionListener {
    private var _field as LauftaktField;
    private var _seq as Number;

    function initialize(field as LauftaktField, seq as Number) {
        ConnectionListener.initialize();
        _field = field;
        _seq = seq;
    }

    function onComplete() as Void {
        _field.onSent(_seq);
    }

    function onError() as Void {
        _field.onFailed(_seq);
    }
}
