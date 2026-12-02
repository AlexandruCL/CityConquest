import { useCallback, useEffect, useState } from 'react';
import { AppState, StyleSheet, Text, View } from 'react-native';
import { StatusBar } from 'expo-status-bar';
import * as Location from 'expo-location';
import { PermissionScreen } from './src/components/PermissionScreen';
import { NavigationContainer } from '@react-navigation/native';
import { createBottomTabNavigator } from '@react-navigation/bottom-tabs';
import { JoinScreen } from './src/screens/JoinScreen';
import { PlayScreen } from './src/screens/PlayScreen';
import { ProfileScreen } from './src/screens/ProfileScreen';
import { TeamScreen } from './src/screens/TeamScreen';
import { Notice } from './src/components/Notice';
import { noticeFor } from './src/notice';
import { nextAlerts, type AlertState } from './src/alerts';
import { loadPlayer } from './src/storage';
import type { GatewayStatus, HexProgress, PlayAlert, Player } from './src/types';

type Permission = 'pending' | 'granted' | 'denied';

const Tab = createBottomTabNavigator();

export default function App() {
  const [permission, setPermission] = useState<Permission>('pending');
  const [player, setPlayer] = useState<Player | null | undefined>(undefined);
  const [alertState, setAlertState] = useState<AlertState>({ alerts: [], lastContested: {} });
  const onFrame = useCallback(
    (f: HexProgress) => {
      if (player) setAlertState((s) => nextAlerts(s.alerts, s.lastContested, f, player.teamId, new Date()));
    },
    [player],
  );

  const [notice, setNotice] = useState<{ text: string; ms: number } | null>(null);
  const [status, setStatus] = useState<GatewayStatus>('connecting');
  const [sanctionsKey, setSanctionsKey] = useState(0);
  const onAlert = useCallback((a: PlayAlert) => {
    const n = noticeFor(a, new Date());
    if (n) setNotice(n); // a null result must not clear a shown notice
    if (a.kind === 'SANCTIONED') setSanctionsKey((k) => k + 1);
  }, []);

  useEffect(() => {
    if (!notice) return;
    const t = setTimeout(() => setNotice(null), notice.ms);
    return () => clearTimeout(t);
  }, [notice]);

  useEffect(() => {
    loadPlayer().then(setPlayer, () => setPlayer(null));
  }, []);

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
      {permission === 'granted' && player === undefined && <Text>Loading</Text>}
      {permission === 'granted' && player === null && <JoinScreen onJoined={setPlayer} />}
      {permission === 'granted' && player && (
        <View style={styles.tabs}>
          <NavigationContainer>
            <Tab.Navigator screenOptions={{ tabBarIcon: () => null, tabBarIconStyle: { display: 'none' }, tabBarLabelStyle: { fontSize: 18, fontWeight: '700', padding: 5 } }}>
              <Tab.Screen name="Map">{() => <PlayScreen player={player} onFrame={onFrame} onAlert={onAlert} onStatus={setStatus} />}</Tab.Screen>
              <Tab.Screen name="Team">{() => <TeamScreen player={player} alerts={alertState.alerts} />}</Tab.Screen>
              <Tab.Screen name="Profile">{() => <ProfileScreen player={player} sanctionsKey={sanctionsKey} />}</Tab.Screen>
            </Tab.Navigator>
          </NavigationContainer>
          {notice && status !== 'disconnected' && <Notice text={notice.text} />}
        </View>
      )}
      <StatusBar style="auto" />
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#fff', alignItems: 'center', justifyContent: 'center' },
  tabs: { flex: 1, alignSelf: 'stretch' },
});
