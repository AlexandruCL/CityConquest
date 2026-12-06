import { useEffect, useMemo, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import * as Location from 'expo-location';
import MapView, { Polygon } from 'react-native-maps';
import { fetchHexes } from '../api';
import { config } from '../config';
import { CaptureRing, PANEL_HEIGHT } from '../components/CaptureRing';
import { connectGateway } from '../gateway';
import { startSteps, type Steps } from '../steps';
import { bboxOf, boundaryOf, cellOf, cellsAround } from '../hexes';
import { TEAM_COLOURS } from '../teams';
import { Banner } from '../components/Banner';
import { SafetyOverlay } from '../components/SafetyOverlay';
import { INITIAL_SAFETY, nextSafety, overlaySpeedKmh, type TimedFix } from '../safety';
import type { Fix as GatewayFix, GatewayStatus, HexProgress, HexState, PlayAlert, Player, TeamId } from '../types';

const GREY = '#9E9E9E';
const ALPHA_35 = '59';

type Fix = { latitude: number; longitude: number };

export function PlayScreen({ player, onFrame, onAlert, onStatus }: { player: Player; onFrame?: (f: HexProgress) => void; onAlert?: (a: PlayAlert) => void; onStatus?: (s: GatewayStatus) => void }) {
  const [fix, setFix] = useState<Fix | null>(null);
  const [hexes, setHexes] = useState<HexState[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<GatewayStatus>('connecting');
  const connected = status === 'connected';
  const [owners, setOwners] = useState<Record<string, TeamId | null>>({});
  const [frame, setFrame] = useState<HexProgress | null>(null);
  const lastFix = useRef<GatewayFix | null>(null);
  const gateway = useRef<ReturnType<typeof connectGateway> | null>(null);
  const steps = useRef<Steps | null>(null);
  const [stepsOff, setStepsOff] = useState(false);
  const prevFix = useRef<TimedFix | null>(null);
  const [safety, setSafety] = useState(INITIAL_SAFETY);
  const [following, setFollowing] = useState(true);
  const map = useRef<MapView>(null);

  useEffect(() => {
    let stopped = false;
    startSteps().then((s) => {
      if (stopped) return s.stop();
      steps.current = s;
      setStepsOff(!s.available);
    });
    return () => {
      stopped = true;
      steps.current?.stop();
    };
  }, []);

  useEffect(() => {
    const g = connectGateway(config.gatewayWsUrl, player.playerId, {
      onStatus: (s) => {
        setStatus(s);
        onStatus?.(s);
      },
      onAlert: (a) => onAlert?.(a),
      onHexProgress: (f) => {
        setFrame(f);
        onFrame?.(f);
        setOwners((o) => (o[f.h3] === f.owner ? o : { ...o, [f.h3]: f.owner }));
      },
    });
    gateway.current = g;
    let timer: ReturnType<typeof setInterval> | undefined;
    const tick = () => lastFix.current && g.sendPosition(lastFix.current, steps.current?.take() ?? 0);
    const sync = (state: string) => {
      clearInterval(timer);
      timer = state === 'active' ? setInterval(tick, 2000) : undefined;
    };
    sync(AppState.currentState ?? 'active');
    const sub = AppState.addEventListener('change', sync);
    return () => {
      sub.remove();
      clearInterval(timer);
      g.close();
    };
  }, []);

  useEffect(() => {
    let sub: Location.LocationSubscription | undefined;
    let cancelled = false;
    // distanceInterval 0: Accuracy.High alone brings a 50 m filter on Android (expo-location), so slow moves never arrive.
    Location.watchPositionAsync({ accuracy: Location.Accuracy.High, timeInterval: 2000, distanceInterval: 0 }, (loc) => {
      const c = loc.coords;
      lastFix.current = {
        lat: c.latitude,
        lon: c.longitude,
        accuracyM: c.accuracy ?? 0,
        speedKmh: c.speed != null && c.speed > 0 ? c.speed * 3.6 : 0,
        mockFlag: loc.mocked ?? false,
      };
      setFix(c);
      const cur = { lat: c.latitude, lon: c.longitude, t: loc.timestamp };
      const speed = overlaySpeedKmh(prevFix.current, { ...cur, reportedKmh: c.speed != null ? c.speed * 3.6 : null });
      prevFix.current = cur;
      setSafety((s) => nextSafety(s, speed));
    }).then((s) => {
      if (cancelled) s.remove();
      else sub = s;
    });
    return () => {
      cancelled = true;
      sub?.remove();
    };
  }, []);

  const currentCell = fix ? cellOf(fix.latitude, fix.longitude) : null;
  const cells = useMemo(() => (currentCell ? cellsAround(currentCell) : []), [currentCell]);
  // Sorted for a stable child order (fewer native moves); the look-based key below is the glitch fix.
  const boundaries = useMemo(() => [...cells].sort().map((c) => ({ cell: c, coordinates: boundaryOf(c) })), [cells]);

  useEffect(() => {
    if (!cells.length) return;
    let stale = false;
    setFailed(false);
    setHexes(null);
    fetchHexes(bboxOf(cells), player.playerId).then(
      (list) => {
        if (stale) return;
        setOwners({});
        setHexes(list);
      },
      () => !stale && setFailed(true),
    );
    return () => {
      stale = true;
    };
  }, [cells, attempt]);

  useEffect(() => {
    if (following && fix) map.current?.animateCamera({ center: { latitude: fix.latitude, longitude: fix.longitude } }, { duration: 500 });
  }, [fix, following]);

  const polygons = useMemo(() => {
    const byCell = new Map(hexes?.map((h) => [h.h3, h]));
    return boundaries.map(({ cell, coordinates }) => {
      const base = byCell.get(cell);
      const hex = base && cell in owners ? { ...base, ownerTeam: owners[cell] } : base;
      const fillColor = hex?.masked ? GREY + ALPHA_35 : hex?.ownerTeam ? TEAM_COLOURS[hex.ownerTeam] + ALPHA_35 : 'transparent';
      const strokeColor = !hex || hex.masked || !hex.ownerTeam ? GREY : TEAM_COLOURS[hex.ownerTeam];
      const strokeWidth = cell === currentCell ? 3 : 1;
      // Keyed by look: react-native-maps Android re-adds a polygon from its cached first-mount options (MapPolygon.getPolygonOptions), so a changed look must mount fresh.
      return <Polygon key={`${cell}:${fillColor}:${strokeColor}:${strokeWidth}`} coordinates={coordinates} fillColor={fillColor} strokeColor={strokeColor} strokeWidth={strokeWidth} />;
    });
  }, [boundaries, hexes, owners, currentCell]);

  if (!fix) {
    return (
      <View style={styles.centre}>
        {connected && <Text style={styles.status}>connected</Text>}
        {status === 'disconnected' && <Banner />}
        {stepsOff && <Text style={styles.note}>Step counter off</Text>}
        <Text style={styles.text}>Finding your location</Text>
      </View>
    );
  }

  return (
    <View style={styles.container}>
      <MapView
        ref={map}
        onPanDrag={() => setFollowing(false)}
        style={StyleSheet.absoluteFill}
        initialRegion={{ latitude: fix.latitude, longitude: fix.longitude, latitudeDelta: 0.01, longitudeDelta: 0.01 }}
        showsUserLocation
        mapPadding={{ top: 0, left: 0, right: 0, bottom: PANEL_HEIGHT }}
      >
        {polygons}
      </MapView>
      {connected && <Text style={styles.status}>connected</Text>}
      {status === 'disconnected' && <Banner />}
      {stepsOff && <Text style={styles.note}>Step counter off</Text>}
      <CaptureRing cell={currentCell} frame={frame} />
      {safety.shown && <SafetyOverlay />}
      {!following && (
        <Pressable accessibilityRole="button" onPress={() => setFollowing(true)} style={[styles.button, styles.recentre]}>
          <Text style={styles.recentreText}>Re-centre</Text>
        </Pressable>
      )}
      {failed && (
        <View style={styles.error}>
          <Text style={styles.text}>Could not load hexes. Check your connection, then retry.</Text>
          <Pressable accessibilityRole="button" onPress={() => setAttempt((n) => n + 1)} style={styles.button}>
            <Text style={styles.buttonText}>Retry</Text>
          </Pressable>
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignSelf: 'stretch' },
  centre: { flex: 1, alignItems: 'center', justifyContent: 'center' },
  status: { position: 'absolute', top: 48, left: 16, fontSize: 14, padding: 4, backgroundColor: '#fff' },
  note: { position: 'absolute', top: 76, left: 16, fontSize: 12, padding: 4, backgroundColor: '#fff' },
  text: { fontSize: 18, textAlign: 'center' },
  error: {
    position: 'absolute',
    left: 16,
    right: 16,
    bottom: PANEL_HEIGHT + 16, // error box sits just above the capture panel
    padding: 16,
    gap: 12,
    alignItems: 'center',
    borderRadius: 8,
    backgroundColor: '#fff',
  },
  button: {
    minWidth: 44,
    minHeight: 44,
    paddingHorizontal: 20,
    justifyContent: 'center',
    alignItems: 'center',
    borderRadius: 8,
    backgroundColor: '#1d4ed8',
  },
  recentre: { position: 'absolute', right: 16, bottom: PANEL_HEIGHT + 16, backgroundColor: '#fff' },
  recentreText: { color: '#111111', fontSize: 16, fontWeight: '600' },
  buttonText: { color: '#fff', fontSize: 16, fontWeight: '600' },
});
