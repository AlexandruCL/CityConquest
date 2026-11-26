import { StyleSheet, Text, View } from 'react-native';

export function SafetyOverlay() {
  return (
    <View style={styles.overlay} accessibilityRole="alert">
      <Text style={styles.title}>Captures paused. Look up.</Text>
      <Text style={styles.body}>You are moving faster than 20 km/h.</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  overlay: { ...StyleSheet.absoluteFill, backgroundColor: 'rgba(17,17,17,0.92)', alignItems: 'center', justifyContent: 'center', padding: 24, gap: 8 },
  title: { color: '#fff', fontSize: 22, fontWeight: 'bold', textAlign: 'center' },
  body: { color: '#fff', fontSize: 16, textAlign: 'center' },
});
