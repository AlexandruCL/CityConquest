import { StyleSheet, Text, View } from 'react-native';
import Svg, { Circle } from 'react-native-svg';
import { TEAM_COLOURS } from '../teams';
import type { HexProgress, TeamId } from '../types';

const SIZE = 96;
const STROKE = 10;
const RADIUS = (SIZE - STROKE) / 2;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;
const TRACK = '#E0E0E0';
const TEAMS: TeamId[] = ['BLUE', 'GREEN', 'RED']; // alphabetical: first wins a tie

export const PANEL_HEIGHT = SIZE + 32;

export function CaptureRing({ cell, frame }: { cell: string | null; frame: HexProgress | null }) {
  const f = cell && frame && frame.h3 === cell ? frame : null;
  const leader = f ? TEAMS.reduce((a, b) => (f.progress[b] > f.progress[a] ? b : a)) : null;
  const pct = f && leader ? f.progress[leader] : 0;

  return (
    <View accessibilityLabel="Capture progress" accessibilityValue={{ min: 0, max: 100, now: pct, text: `${pct}%` }} style={styles.panel}>
      <View style={styles.ring}>
        <Svg width={SIZE} height={SIZE} style={StyleSheet.absoluteFill}>
          <Circle cx={SIZE / 2} cy={SIZE / 2} r={RADIUS} stroke={TRACK} strokeWidth={STROKE} fill="none" />
          {leader && pct > 0 && (
            <Circle
              cx={SIZE / 2}
              cy={SIZE / 2}
              r={RADIUS}
              stroke={TEAM_COLOURS[leader]}
              strokeWidth={STROKE}
              fill="none"
              strokeDasharray={`${(CIRCUMFERENCE * pct) / 100} ${CIRCUMFERENCE}`}
              rotation={-90}
              origin={`${SIZE / 2}, ${SIZE / 2}`}
            />
          )}
        </Svg>
        <Text style={styles.pct}>{pct}%</Text>
      </View>
      <View style={styles.lines}>
        {f && leader ? (
          <>
            {pct > 0 && <Text style={styles.text}>{leader} leads</Text>}
            <Text style={styles.text}>owner: {f.owner ?? 'none'}</Text>
            <Text style={styles.text}>{`RED ${f.presence.RED}  BLUE ${f.presence.BLUE}  GREEN ${f.presence.GREEN}`}</Text>
          </>
        ) : (
          <Text style={styles.text}>Stand in a hex to capture it</Text>
        )}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  panel: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    height: PANEL_HEIGHT,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 16,
    paddingHorizontal: 16,
    backgroundColor: '#FFFFFF',
  },
  ring: { width: SIZE, height: SIZE, alignItems: 'center', justifyContent: 'center' },
  pct: { fontSize: 22, fontWeight: '700', color: '#111111' },
  lines: { flex: 1, gap: 4 },
  text: { fontSize: 16, color: '#111111' },
});
