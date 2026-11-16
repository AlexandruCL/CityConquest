import { useEffect, useState } from 'react';
import { AppState, StyleSheet, Text, View } from 'react-native';
import { StatusBar } from 'expo-status-bar';
import * as Location from 'expo-location';
import { PermissionScreen } from './src/components/PermissionScreen';
import { PlayScreen } from './src/screens/PlayScreen';

type Permission = 'pending' | 'granted' | 'denied';

export default function App() {
  const [permission, setPermission] = useState<Permission>('pending');

  useEffect(() => {
    const toState = (r: Location.LocationPermissionResponse): Permission =>
      r.granted ? 'granted' : 'denied';
    Location.requestForegroundPermissionsAsync().then((r) => setPermission(toState(r)));
    // Returning from the settings app: re-check without prompting.
    const sub = AppState.addEventListener('change', (s) => {
      if (s === 'active') {
        Location.getForegroundPermissionsAsync().then((r) => r.granted && setPermission('granted'));
      }
    });
    return () => sub.remove();
  }, []);

  return (
    <View style={styles.container}>
      {permission === 'pending' && <Text>Checking location permission</Text>}
      {permission === 'denied' && <PermissionScreen />}
      {permission === 'granted' && <PlayScreen />}
      <StatusBar style="auto" />
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#fff', alignItems: 'center', justifyContent: 'center' },
});
