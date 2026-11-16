import { useEffect, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import * as Location from 'expo-location';

export function PlayScreen() {
  const [fix, setFix] = useState<{ latitude: number; longitude: number } | null>(null);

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

  return (
    <View style={styles.container}>
      <Text>{fix ? `${fix.latitude}, ${fix.longitude}` : 'Finding your location'}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center' },
});
