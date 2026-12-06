import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useFocusEffect } from '@react-navigation/native';
import { fetchMe, fetchPlayerRanks, type Rank } from '../api';
import { formatPoints, TEAM_COLOURS } from '../teams';
import { fmtDate, fmtDateTime } from '../notice';
import type { Player, Sanction } from '../types';

type Load<T> = { state: 'loading' } | { state: 'error' } | { state: 'ok'; data: T };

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

function sanctionRow(s: Sanction, now: number): string {
  if (s.level === 'WARN') return `Warning  ${fmtDate(s.startsAt)}`;
  if (s.endsAt && new Date(s.endsAt).getTime() > now) return `Suspended until ${fmtDateTime(s.endsAt)}`;
  return `Suspended ${s.level === 'SUSPEND_24H' ? '24 h' : '7 days'}  ${fmtDate(s.startsAt)}`;
}

export function ProfileScreen({ player, sanctionsKey = 0 }: { player: Player; sanctionsKey?: number }) {
  const id = player.playerId;
  const fetchYou = useCallback(() => fetchMe(id), [id]);
  const fetchSeason = useCallback(() => fetchPlayerRanks(id), [id]);
  const [you, runYou] = useSection<{ player: Player; sanctions: Sanction[] }>(fetchYou);
  const [season, runSeason] = useSection<Rank[]>(fetchSeason);

  useFocusEffect(
    useCallback(() => {
      runYou();
      runSeason();
    }, [runYou, runSeason]),
  );

  const firstKey = useRef(sanctionsKey);
  useEffect(() => {
    if (sanctionsKey !== firstKey.current) runYou();
  }, [sanctionsKey, runYou]);

  return (
    <ScrollView contentContainerStyle={styles.body}>
      <Section title="You" load={you} retry={runYou}>
        {({ player: p }) => (
          <>
            <Text>{p.handle}</Text>
            <Text style={{ color: TEAM_COLOURS[p.teamId] }}>{p.teamId}</Text>
          </>
        )}
      </Section>
      <Section title="Season" load={season} retry={runSeason}>
        {(rows) => {
          const mine = rows.find((r) => r.id === id);
          return mine ? <Text>{`Rank ${mine.rank}  Score ${formatPoints(mine.score)}`}</Text> : <Text>Not ranked yet</Text>;
        }}
      </Section>
      <Section title="Sanctions and warnings" load={you} retry={runYou}>
        {({ sanctions }) => sanctions.length === 0
          ? <Text>None</Text>
          : sanctions.map((s) => <Text key={s.proposalId}>{sanctionRow(s, Date.now())}</Text>)}
      </Section>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  body: { padding: 16, gap: 16 },
  section: { gap: 4 },
  title: { fontSize: 18, fontWeight: '600' },
  retry: { borderWidth: 1, borderColor: '#1F2937', borderRadius: 6, paddingVertical: 8, paddingHorizontal: 16, minHeight: 44, alignSelf: 'flex-start', justifyContent: 'center' },
  retryText: { fontSize: 14 },
});
