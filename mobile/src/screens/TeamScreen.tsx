import { useCallback, useState, type ReactNode } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useFocusEffect } from '@react-navigation/native';
import { fetchDominance, fetchTeamRanks, type Dominance, type Rank } from '../api';
import { alertText, hexTail, type Alert } from '../alerts';
import { formatPoints, TEAM_COLOURS } from '../teams';
import type { Player, TeamId } from '../types';

type Load<T> = { state: 'loading' } | { state: 'error' } | { state: 'ok'; data: T };

const DAY = 86_400_000;
const utcDate = (ms: number) => new Date(ms).toISOString().slice(0, 10);

export function topHexes(rows: Dominance[], team: TeamId): { h3: string; pct: number }[] {
  return rows
    .map((r) => ({ h3: r.h3, share: r.timeShare[team] ?? 0 }))
    .filter((r) => r.share > 0)
    .sort((a, b) => b.share - a.share)
    .slice(0, 5)
    .map((r) => ({ h3: r.h3, pct: Math.round(r.share * 100) }));
}

function useSection<T>(fetcher: () => Promise<T>): [Load<T>, () => void] {
  const [load, setLoad] = useState<Load<T>>({ state: 'loading' });
  const run = useCallback(() => {
    setLoad({ state: 'loading' });
    fetcher().then(
      (data) => setLoad({ state: 'ok', data }),
      () => setLoad({ state: 'error' }),
    );
  }, [fetcher]);
  return [load, run];
}

function Section<T>({ title, load, retry, children }: {
  title: string; load: Load<T>; retry: () => void; children: (d: T) => ReactNode;
}) {
  return (
    <View style={styles.section}>
      <Text style={styles.title}>{title}</Text>
      {load.state === 'loading' && <Text>{`Loading ${title.toLowerCase()}…`}</Text>}
      {load.state === 'error' && (
        <>
          <Text>Could not reach the server. Check your connection, then retry.</Text>
          <Pressable accessibilityRole="button" onPress={retry} style={styles.retry}>
            <Text style={styles.retryText}>Retry</Text>
          </Pressable>
        </>
      )}
      {load.state === 'ok' && children(load.data)}
    </View>
  );
}

export function TeamScreen({ player, alerts }: { player: Player; alerts: Alert[] }) {
  const id = player.playerId;
  const fetchPoints = useCallback(() => fetchTeamRanks(id), [id]);
  const fetchTop = useCallback(() => {
    const now = Date.now();
    return fetchDominance(utcDate(now - 6 * DAY), utcDate(now), id);
  }, [id]);
  const [points, runPoints] = useSection<Rank[]>(fetchPoints);
  const [top, runTop] = useSection<Dominance[]>(fetchTop);

  useFocusEffect(
    useCallback(() => {
      runPoints();
      runTop();
    }, [runPoints, runTop]),
  );

  return (
    <ScrollView contentContainerStyle={styles.body}>
      <Section title="Points" load={points} retry={runPoints}>
        {(rows) =>
          rows.length === 0 ? (
            <Text>No points yet. Your team scores for every hex it holds.</Text>
          ) : (
            [...rows].sort((a, b) => a.rank - b.rank).map((r) => (
              <Text
                key={r.id}
                style={[{ color: TEAM_COLOURS[r.id as TeamId] }, r.id === player.teamId && styles.mine]}
              >
                {r.id} {formatPoints(r.score)}
              </Text>
            ))
          )
        }
      </Section>
      <Section title="Top hexes" load={top} retry={runTop}>
        {(rows) => {
          const t = topHexes(rows, player.teamId);
          return t.length === 0 ? (
            <Text>No hexes held this week. Walk into a hex to start capturing it.</Text>
          ) : (
            t.map((h) => <Text key={h.h3}>{`…${hexTail(h.h3)}  ${h.pct}%`}</Text>)
          );
        }}
      </Section>
      <View style={styles.section}>
        <Text style={styles.title}>Alerts</Text>
        {alerts.length === 0 ? <Text>No alerts</Text> : alerts.map((a, i) => <Text key={i}>{alertText(a)}</Text>)}
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  body: { padding: 16, gap: 16 },
  section: { gap: 4 },
  title: { fontSize: 18, fontWeight: '600' },
  mine: { fontWeight: '700' },
  retry: { borderWidth: 1, borderColor: '#1F2937', borderRadius: 6, paddingVertical: 8, paddingHorizontal: 16, minHeight: 44, alignSelf: 'flex-start', justifyContent: 'center' },
  retryText: { fontSize: 14 },
});
