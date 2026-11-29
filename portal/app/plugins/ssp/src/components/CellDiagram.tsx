import { RefObject, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Background, Controls, Edge, Handle, MarkerType, Node, NodeProps, Position, ReactFlow, ReactFlowProvider,
  useReactFlow,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { Box, FormControl, InputLabel, MenuItem, Paper, Select, Typography, useTheme } from '@material-ui/core';
import CloudIcon from '@material-ui/icons/Cloud';
import BusinessIcon from '@material-ui/icons/Business';
import AppsIcon from '@material-ui/icons/Apps';
import { ComponentReleases } from '../api';
import { PhaseChip } from './PhaseChip';
import { bindingState } from './ComponentPage';
import { CellComponent, cellModel, grid, ranks } from './flow';

const W = 230;
const H = 120;
const DX = W + 140;
const DY = H + 50;
const PAD = 60;

type CellNode = Node<{ label: string; environment: string }, 'cell'>;
type ComponentNode = Node<{ c: CellComponent; open: () => void }, 'component'>;
type GatewayNode = Node<{ label: string; kind: 'internet' | 'organization' | 'outside'; open?: () => void }, 'gateway'>;

const CellBoundary = ({ data }: NodeProps<CellNode>) => {
  const theme = useTheme();
  return (
    <div
      style={{
        width: '100%',
        height: '100%',
        border: `2px dashed ${theme.palette.primary.main}`,
        borderRadius: 28,
        background: theme.palette.type === 'dark' ? 'rgba(144,202,249,0.04)' : 'rgba(25,118,210,0.04)',
      }}
    >
      <Typography variant="subtitle2" style={{ padding: '10px 20px', color: theme.palette.primary.main }}>
        {data.label} · {data.environment}
      </Typography>
      <Handle id="in" type="target" position={Position.Left} isConnectable={false} style={{ opacity: 0 }} />
    </div>
  );
};

const ComponentBox = ({ data }: NodeProps<ComponentNode>) => {
  const { c } = data;
  return (
    <Paper
      elevation={2}
      onClick={data.open}
      style={{ width: W, minHeight: H, padding: 10, cursor: 'pointer', boxSizing: 'border-box' }}
      title={`Open ${c.name}`}
    >
      <Handle type="target" position={Position.Left} isConnectable={false} style={{ opacity: 0 }} />
      <Handle id="top" type="target" position={Position.Top} isConnectable={false} style={{ opacity: 0 }} />
      <Box display="flex" alignItems="center" style={{ gap: 6 }}>
        <AppsIcon fontSize="small" color="primary" />
        <Typography variant="subtitle2" noWrap style={{ flex: 1 }}>{c.name}</Typography>
      </Box>
      <Typography variant="caption" color="textSecondary" component="div">{c.type}</Typography>
      <Box marginTop={0.5}><PhaseChip phase={c.state} /></Box>
      <Typography variant="caption" color="textSecondary" component="div" noWrap>
        {c.release ?? 'no release here'}
      </Typography>
      {c.endpoints.length > 0 && (
        <Typography variant="caption" component="div" noWrap>
          {c.endpoints.map(e => `${e.name} (${e.visibility})`).join(', ')}
        </Typography>
      )}
      <Handle type="source" position={Position.Right} isConnectable={false} style={{ opacity: 0 }} />
    </Paper>
  );
};

const Gateway = ({ data }: NodeProps<GatewayNode>) => {
  const theme = useTheme();
  const Icon = data.kind === 'internet' ? CloudIcon : data.kind === 'organization' ? BusinessIcon : AppsIcon;
  return (
    <Paper
      variant="outlined"
      onClick={data.open}
      style={{
        padding: '8px 12px', display: 'flex', alignItems: 'center', gap: 8, maxWidth: 220,
        cursor: data.open ? 'pointer' : 'default', borderStyle: data.kind === 'outside' ? 'dashed' : 'solid',
      }}
    >
      <Handle type="target" position={Position.Left} isConnectable={false} style={{ opacity: 0 }} />
      <Icon fontSize="small" style={{ color: theme.palette.text.secondary }} />
      <Typography variant="body2">{data.label}</Typography>
      <Handle type="source" position={Position.Right} isConnectable={false} style={{ opacity: 0 }} />
      <Handle id="down" type="source" position={Position.Bottom} isConnectable={false} style={{ opacity: 0 }} />
    </Paper>
  );
};

const nodeTypes = { cell: CellBoundary, component: ComponentBox, gateway: Gateway };

/**
 * OpenChoreo's cell diagram for one application in one environment: the components in the cell,
 * the calls between them (resolved dependencies), the calls out of the cell, and how the internet
 * and the organization reach it (external, internal and namespace endpoints).
 */
/** Bottom padding of the page content (.ssp-content), kept below the diagram. */
const PAGE_BOTTOM = 48;
const MIN_HEIGHT = 420;

/**
 * The height that takes the element from where it starts to the bottom of the window, so the
 * diagram fills the tab whatever the screen size. Follows window resizes; never below MIN_HEIGHT.
 * `shown` measures again when the element appears (the first component of an application).
 */
export function useFillHeight(ref: RefObject<HTMLElement>, shown = true): number {
  const [height, setHeight] = useState(MIN_HEIGHT);
  useLayoutEffect(() => {
    const measure = () => {
      if (!ref.current) return;
      const top = ref.current.getBoundingClientRect().top + window.scrollY;
      setHeight(Math.max(MIN_HEIGHT, Math.floor(window.innerHeight - top - PAGE_BOTTOM)));
    };
    measure();
    window.addEventListener('resize', measure);
    return () => window.removeEventListener('resize', measure);
  }, [ref, shown]);
  return height;
}

/** Fits the diagram again when its box changes size (fitView alone runs only once). */
const RefitOnResize = ({ height }: { height: number }) => {
  const { fitView } = useReactFlow();
  useEffect(() => {
    const t = window.setTimeout(() => fitView({ padding: 0.1, maxZoom: 1 }), 0);
    return () => window.clearTimeout(t);
  }, [height, fitView]);
  return null;
};

export const CellDiagram = ({ application, items, environments }: {
  application: string; items: ComponentReleases[]; environments: string[];
}) => {
  const theme = useTheme();
  const navigate = useNavigate();
  const deployed = environments.filter(e => items.some(c => c.bindings.some(b => b.environment === e)));
  const [chosen, setChosen] = useState<string>();
  const env = chosen ?? deployed[0] ?? environments[0] ?? '';

  const { nodes, edges } = useMemo(() => {
    const m = cellModel(application, items, env, bindingState);
    const names = m.components.map(c => c.name);
    const inside = new Set(names);
    const internal = m.calls.filter(c => inside.has(c.to));
    const pos = grid(names, ranks(names, internal.map(c => [c.from, c.to])), DX, DY);
    const cols = Math.max(1, ...Array.from(pos.values()).map(p => p.x / DX + 1));
    const rows = Math.max(1, ...Array.from(pos.values()).map(p => p.y / DY + 1));
    const cellW = cols * DX - (DX - W) + 2 * PAD;
    const cellH = rows * DY - (DY - H) + 2 * PAD + 20;
    const left = 0;

    const n: Node[] = [
      {
        id: 'cell', type: 'cell', position: { x: left, y: 0 }, data: { label: application, environment: env },
        style: { width: cellW, height: cellH }, draggable: false, selectable: false, zIndex: -1,
      } as CellNode,
      ...m.components.map(c => ({
        id: `c:${c.name}`, type: 'component', parentId: 'cell', extent: 'parent' as const,
        position: { x: PAD + pos.get(c.name)!.x, y: PAD + 20 + pos.get(c.name)!.y },
        data: { c, open: () => navigate(`/ssp/applications/${application}/components/${c.name}`) },
      } as ComponentNode)),
    ];
    const e: Edge[] = [];
    const colour = (state?: string) => (state === 'Ready' ? theme.palette.success.main : state ? theme.palette.warning.main : theme.palette.text.disabled);
    const edge = (id: string, source: string, target: string, label: string | undefined, stroke: string, dashed = false): Edge => ({
      id, source, target, label, type: 'smoothstep',
      markerEnd: { type: MarkerType.ArrowClosed, color: stroke },
      style: { stroke, strokeWidth: 2, strokeDasharray: dashed ? '6 4' : undefined },
      labelStyle: { fontSize: 11, fill: theme.palette.text.primary },
      labelBgStyle: { fill: theme.palette.background.paper },
      labelBgPadding: [4, 2] as [number, number],
    });

    const gateways: { id: string; kind: 'internet' | 'organization'; label: string; to: typeof m.internet }[] = [
      { id: 'g:internet', kind: 'internet', label: 'Internet', to: m.internet },
      { id: 'g:org', kind: 'organization', label: 'Organization', to: m.organization },
    ];
    // The internet and the organization sit above the cell and point down at the components they reach.
    gateways.filter(g => g.to.length).forEach((g, i) => {
      const firstTarget = pos.get(g.to[0].component);
      const x = left + PAD + (firstTarget?.x ?? 0) + i * 60;
      n.push({ id: g.id, type: 'gateway', position: { x, y: -130 + i * 50 }, data: { label: g.label, kind: g.kind } } as GatewayNode);
      for (const t of g.to) {
        e.push({
          ...edge(`${g.id}->${t.component}/${t.endpoint}`, g.id, `c:${t.component}`, `${t.endpoint}`, theme.palette.info.main),
          sourceHandle: 'down',
          targetHandle: 'top',
        });
      }
    });

    m.outside.forEach((o, i) => {
      const [app, comp] = o.includes('/') ? o.split('/') : [application, o];
      n.push({
        id: `o:${o}`, type: 'gateway', position: { x: left + cellW + 140, y: 40 + i * 90 },
        data: {
          label: o.includes('/') ? o : `${o} (not in ${application})`,
          kind: 'outside',
          open: () => navigate(`/ssp/applications/${app}/components/${comp}`),
        },
      } as GatewayNode);
    });

    m.calls.forEach((c, i) => {
      const target = inside.has(c.to) ? `c:${c.to}` : `o:${c.to}`;
      e.push(edge(`call${i}`, `c:${c.from}`, target, c.endpoint, colour(c.state), c.state !== 'Ready'));
    });
    return { nodes: n, edges: e };
  }, [application, items, env, theme, navigate]);

  const box = useRef<HTMLDivElement>(null);
  const height = useFillHeight(box, items.length > 0);

  if (items.length === 0) {
    return <Typography color="textSecondary">No components yet: create one and it appears in the cell.</Typography>;
  }
  return (
    <>
      <Box display="flex" alignItems="center" marginBottom={2} style={{ gap: 16 }}>
        <FormControl size="small" variant="outlined" style={{ minWidth: 160 }}>
          <InputLabel id="cell-env">Environment</InputLabel>
          <Select labelId="cell-env" label="Environment" value={env} onChange={ev => setChosen(String(ev.target.value))}>
            {environments.map(x => <MenuItem key={x} value={x}>{x}</MenuItem>)}
          </Select>
        </FormControl>
        <Typography variant="body2" color="textSecondary">
          Solid arrows are calls that resolve; dashed ones do not (yet). Blue arrows come in through endpoints visible to
          the organization or the internet. Click a component to open it.
        </Typography>
      </Box>
      <div ref={box} style={{ height, border: `1px solid ${theme.palette.divider}`, borderRadius: 4 }}>
        <ReactFlowProvider>
          <ReactFlow
            key={env}
            nodes={nodes}
            edges={edges}
            nodeTypes={nodeTypes}
            colorMode={theme.palette.type === 'dark' ? 'dark' : 'light'}
            fitView
            minZoom={0.2}
            maxZoom={1.5}
            fitViewOptions={{ padding: 0.1, maxZoom: 1 }}
            zoomOnScroll={false}
            preventScrolling={false}
            nodesConnectable={false}
            nodesDraggable={false}
          >
            <Background gap={24} />
            <Controls showInteractive={false} />
            <RefitOnResize height={height} />
          </ReactFlow>
        </ReactFlowProvider>
      </div>
    </>
  );
};
