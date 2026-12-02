import { useState } from 'react';
import { Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { fetchMe, joinPlayer, ApiError } from '../api';
import { savePlayer } from '../storage';
import { TEAM_COLOURS } from '../teams';
import type { Player, TeamId } from '../types';

const TEAMS: TeamId[] = ['RED', 'BLUE', 'GREEN'];

// Dev auth only; Keycloak replaces it.
const newPlayerId = () => 'pl_' + Array.from({ length: 12 }, () => Math.floor(Math.random() * 16).toString(16)).join('');

export function JoinScreen({ onJoined }: { onJoined: (p: Player) => void }) {
  const [handle, setHandle] = useState('');
  const [teamId, setTeamId] = useState<TeamId>('RED');
  const [playerId] = useState(newPlayerId);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const finish = async (p: Player) => {
    await savePlayer(p);
    onJoined(p);
  };

  const join = async () => {
    setBusy(true);
    setError(null);
    const player: Player = { playerId, handle, teamId };
    try {
      await finish(await joinPlayer(player));
    } catch (e) {
      const status = e instanceof ApiError ? e.status : 0;
      if (status === 400) setError('Handle must be 3 to 20 characters.');
      else if (status === 409) {
        try {
          await finish((await fetchMe(playerId)).player);
          return;
        } catch {
          setError('That handle is taken. Try another.');
        }
      } else setError('Could not reach the server. Try again.');
    }
    setBusy(false);
  };

  return (
    <View style={styles.container}>
      <Text style={styles.title}>Join a team</Text>
      <TextInput
        style={styles.input}
        placeholder="Handle (3 to 20 characters)"
        value={handle}
        onChangeText={setHandle}
        autoCapitalize="none"
        autoCorrect={false}
      />
      <View style={styles.teams}>
        {TEAMS.map((t) => (
          <Pressable
            key={t}
            accessibilityRole="button"
            onPress={() => setTeamId(t)}
            style={[styles.team, { backgroundColor: TEAM_COLOURS[t] }, teamId === t && styles.selected]}
          >
            <Text style={styles.buttonText}>{t}</Text>
          </Pressable>
        ))}
      </View>
      {error && <Text style={styles.error}>{error}</Text>}
      <Pressable accessibilityRole="button" disabled={busy} onPress={join} style={[styles.join, busy && styles.disabled]}>
        <Text style={styles.buttonText}>Join</Text>
      </Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignSelf: 'stretch', padding: 24, gap: 16, justifyContent: 'center' },
  title: { fontSize: 24, fontWeight: '700' },
  input: { minHeight: 44, borderWidth: 1, borderColor: '#9E9E9E', borderRadius: 8, paddingHorizontal: 12, fontSize: 16 },
  teams: { flexDirection: 'row', gap: 8 },
  team: { flex: 1, minHeight: 44, borderRadius: 8, justifyContent: 'center', alignItems: 'center', opacity: 0.55 },
  selected: { opacity: 1, borderWidth: 3, borderColor: '#111111' },
  join: { minHeight: 44, borderRadius: 8, backgroundColor: '#1d4ed8', justifyContent: 'center', alignItems: 'center' },
  disabled: { opacity: 0.5 },
  buttonText: { color: '#fff', fontSize: 16, fontWeight: '600' },
  error: { color: '#B91C1C', fontSize: 14 },
});
