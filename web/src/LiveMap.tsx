import { useEffect, useMemo, useRef, useState } from 'react';
import type { FeatureCollection, Polygon } from 'geojson';
import { cellToBoundary, cellToLatLng } from 'h3-js';
import maplibregl, { type GeoJSONSource } from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import { query, useApi } from './api';
import { colors, teams, type Capture, type Hex } from './types';
import { Feedback } from './ui';

const center: [number, number] = [21.228, 45.754];
const sourceId = 'arena-hexes';
const mapStyle = import.meta.env.VITE_MAP_STYLE || 'https://tiles.openfreemap.org/styles/positron';

export function features(hexes: Hex[]): FeatureCollection<Polygon> {
  return {
    type: 'FeatureCollection',
    features: hexes.map(hex => {
      const ring = cellToBoundary(hex.h3, true);
      return {
        type: 'Feature', id: hex.h3, geometry: { type: 'Polygon', coordinates: [ring] },
        properties: {
          id: hex.h3,
          fill: hex.masked ? '#586479' : hex.ownerTeam ? colors[hex.ownerTeam] : '#8191a4',
          stroke: hex.contested ? '#a14fdf' : hex.ownerTeam ? colors[hex.ownerTeam] : '#8191a4',
          width: hex.contested ? 3 : 1.3,
        },
      };
    }),
  };
}

export default function LiveMap({ token, revision }: { token: string; revision: number }) {
  const container = useRef<HTMLDivElement>(null);
  const map = useRef<maplibregl.Map | null>(null);
  const [ready, setReady] = useState(false);
  const [mapError, setMapError] = useState('');
  const [bounds, setBounds] = useState('21.14,45.70,21.31,45.80');
  const [selected, select] = useState('');
  const hexes = useApi<Hex[]>(query('hexes', { bbox: bounds, res: 9 }), token, revision);
  const history = useApi<Capture[]>(selected ? query('hexes/' + selected + '/history') : null, token, revision);
  const data = useMemo(() => features(hexes.data ?? []), [hexes.data]);
  const hex = hexes.data?.find(cell => cell.h3 === selected);

  useEffect(() => {
    let instance: maplibregl.Map;
    try {
      instance = new maplibregl.Map({
        container: container.current!, style: mapStyle, center, zoom: 12.5, minZoom: 9, maxZoom: 19,
        maxBounds: [[20.7, 45.4], [21.8, 46.1]],
      });
    } catch {
      setMapError('The map requires WebGL. Use the viewport hex list below.');
      return;
    }
    map.current = instance;
    const viewport = () => setBounds(instance.getBounds().toArray().flat().map(value => value.toFixed(5)).join(','));
    instance.addControl(new maplibregl.NavigationControl({ showCompass: false }), 'top-left');
    instance.addControl(new maplibregl.ScaleControl(), 'bottom-right');
    instance.on('moveend', viewport);
    instance.on('error', () => setMapError('A map resource could not be loaded.'));
    instance.on('load', () => {
      instance.addSource(sourceId, { type: 'geojson', data: features([]) });
      instance.addLayer({ id: 'hex-fill', type: 'fill', source: sourceId,
        paint: { 'fill-color': ['get', 'fill'], 'fill-opacity': 0.38 } });
      instance.addLayer({ id: 'hex-line', type: 'line', source: sourceId,
        paint: { 'line-color': ['get', 'stroke'], 'line-width': ['get', 'width'] } });
      instance.on('click', 'hex-fill', event => {
        const cell = event.features?.[0]?.properties.id;
        if (typeof cell === 'string') select(cell);
      });
      instance.on('mouseenter', 'hex-fill', () => { instance.getCanvas().style.cursor = 'pointer'; });
      instance.on('mouseleave', 'hex-fill', () => { instance.getCanvas().style.cursor = ''; });
      setMapError('');
      setReady(true);
      viewport();
    });
    return () => { instance.remove(); map.current = null; };
  }, []);

  useEffect(() => {
    if (ready) (map.current?.getSource(sourceId) as GeoJSONSource | undefined)?.setData(data);
  }, [data, ready]);

  useEffect(() => {
    if (!ready || !map.current) return;
    map.current.setPaintProperty('hex-fill', 'fill-opacity', ['case', ['==', ['get', 'id'], selected], 0.7, 0.38]);
  }, [ready, selected]);

  return <div className="map-layout">
    <section className="map-panel" aria-label="Timișoara map">
      <div ref={container} className="map-canvas" />
      {(hexes.error || mapError) && <p className="map-message error" role="alert">{hexes.error || mapError}</p>}
      {!hexes.error && !mapError && (!ready || !hexes.data?.length) &&
        <p className="map-message" role="status">{!ready ? 'Loading city map…' : hexes.loading ? 'Loading hexes…' : 'No activity in this viewport.'}</p>}
      <div className="legend">
        <strong>Hex ownership</strong>
        {teams.map(team => <div key={team}><i style={{ background: colors[team] }} /> {team.toLowerCase()}</div>)}
        <div><i style={{ background: '#8191a4' }} /> Unclaimed</div>
        <div><i className="contested-mark" /> Contested</div>
      </div>
    </section>
    <section className="panel inspector">
      <h2>Hex details</h2>
      {hexes.data && hexes.data.length > 0 && <label className="cell-select">Viewport hex
        <select value={selected} onChange={event => select(event.target.value)}>
          <option value="">Select a hex</option>
          {!hex && selected && <option value={selected}>{selected}</option>}
          {hexes.data.map(cell => <option value={cell.h3} key={cell.h3}>{cell.h3}</option>)}
        </select></label>}
      {!selected && <p className="feedback">Select a hex to view capture progress and history.</p>}
      {selected && <>
        <dl className="details">
          <dt>H3 index</dt><dd className="mono">{selected}</dd>
          <dt>Centre</dt><dd>{cellToLatLng(selected).map(value => value.toFixed(5)).join(', ')}</dd>
          {hex && <>
            <dt>Owner</dt><dd>{hex.ownerTeam || 'Unclaimed'}</dd>
            <dt>State</dt><dd>{hex.masked ? 'Masked' : hex.contested ? 'Contested' : 'Open'}</dd>
            <dt>Weight</dt><dd>{hex.weight}</dd>
          </>}
        </dl>
        {hex && <div className="progress-list">{teams.map(team =>
          <div key={team}><label htmlFor={'progress-' + team}>{team} <span>{hex.progress[team] ?? 0}%</span></label>
            <progress id={'progress-' + team} style={{ color: colors[team] }} max={100} value={hex.progress[team] ?? 0} />
          </div>)}</div>}
        <h3>Capture history</h3>
        <Feedback {...history} empty={!history.data?.length}>
          <table><thead><tr><th>Time</th><th>Event</th><th>Team</th></tr></thead><tbody>
            {history.data?.map(event => <tr key={event.eventId}>
              <td>{event.ledgerTs ? new Date(event.ledgerTs).toLocaleString() : 'None'}</td>
              <td>{event.type.replace(/([a-z])([A-Z])/g, '$1 $2')}{event.reason ? ' (' + event.reason + ')' : ''}</td>
              <td>{event.toTeam ?? 'None'}</td>
            </tr>)}
          </tbody></table>
        </Feedback>
      </>}
    </section>
  </div>;
}
