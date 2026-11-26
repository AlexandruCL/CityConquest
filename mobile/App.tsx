import { useEffect, useState } from 'react';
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
import { loadPlayer } from './src/storage';
import type { Player } from './src/types';

type Permission = 'pending' | 'granted' | 'denied';

const Tab = createBottomTabNavigator();

export default function App() {
  const [permission, setPermission] = useState<Permission>('pending');
  const [player, setPlayer] = useState<Player | null | undefined>(undefined);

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
            <Tab.Navigator screenOptions={{ tabBarIcon: () => null }}>
              <Tab.Screen name="Map">{() => <PlayScreen player={player} />}</Tab.Screen>
              <Tab.Screen name="Team" component={TeamScreen} />
              <Tab.Screen name="Profile" component={ProfileScreen} />
            </Tab.Navigator>
          </NavigationContainer>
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
