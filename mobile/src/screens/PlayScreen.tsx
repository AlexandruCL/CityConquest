import { useEffect, useMemo, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import * as Location from 'expo-location';
import MapView, { Polygon } from 'react-native-maps';
import { fetchHexes } from '../api';
import { bboxOf, boundaryOf, cellOf, cellsAround } from '../hexes';
import { TEAM_COLOURS } from '../teams';
import type { HexState } from '../types';

const GREY = '#9E9E9E';
const ALPHA_35 = '59';

type Fix = { latitude: number; longitude: number };

export function PlayScreen() {
  const [fix, setFix] = useState<Fix | null>(null);
  const [hexes, setHexes] = useState<HexState[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let sub: Location.LocationSubscription | undefined;
    let cancelled = false;
    Location.watchPositionAsync({ accuracy: Location.Accuracy.High, timeInterval: 2000 }, (loc) => setFix(loc.coords)).then((s) => {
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
  const boundaries = useMemo(() => cells.map((c) => ({ cell: c, coordinates: boundaryOf(c) })), [cells]);

  useEffect(() => {
    if (!cells.length) return;
    let stale = false;
    setFailed(false);
    setHexes(null);
    fetchHexes(bboxOf(cells)).then(
      (list) => !stale && setHexes(list),
      () => !stale && setFailed(true),
    );
    return () => {
      stale = true;
    };
  }, [cells, attempt]);

  const polygons = useMemo(() => {
    const byCell = new Map(hexes?.map((h) => [h.h3, h]));
    return boundaries.map(({ cell, coordinates }) => {
      const hex = byCell.get(cell);
      const fillColor = hex?.masked ? GREY + ALPHA_35 : hex?.ownerTeam ? TEAM_COLOURS[hex.ownerTeam] + ALPHA_35 : 'transparent';
      const strokeColor = !hex || hex.masked || !hex.ownerTeam ? GREY : TEAM_COLOURS[hex.ownerTeam];
      return <Polygon key={cell} coordinates={coordinates} fillColor={fillColor} strokeColor={strokeColor} strokeWidth={cell === currentCell ? 3 : 1} />;
    });
  }, [boundaries, hexes, currentCell]);

  if (!fix) {
    return (
      <View style={styles.centre}>
        <Text style={styles.text}>Finding your location</Text>
      </View>
    );
  }

  return (
    <View style={styles.container}>
      <MapView
        style={StyleSheet.absoluteFill}
        initialRegion={{ latitude: fix.latitude, longitude: fix.longitude, latitudeDelta: 0.01, longitudeDelta: 0.01 }}
        showsUserLocation
      >
        {polygons}
      </MapView>
      {failed && (
        <View style={styles.error}>
          <Text style={styles.text}>Could not load hexes</Text>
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
  text: { fontSize: 18, textAlign: 'center' },
  error: {
    position: 'absolute',
    left: 16,
    right: 16,
    bottom: 32,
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
  buttonText: { color: '#fff', fontSize: 16, fontWeight: '600' },
});
