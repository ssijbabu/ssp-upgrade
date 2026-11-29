import { ReactNode, useMemo } from 'react';
import {
  BaseEdge, Controls, Edge, EdgeLabelRenderer, EdgeProps, getSmoothStepPath, Handle, MarkerType, Node, NodeProps,
  Position, ReactFlow, ReactFlowProvider,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { Button, Chip, Typography, useTheme } from '@material-ui/core';
import CheckIcon from '@material-ui/icons/Check';
import { Pipeline } from '../api';
import { environmentOrder } from './common';
import { grid, promotionEdges, ranks } from './flow';

/** What a promotion edge shows, and does when its button is pressed. */
export type PromotionAction = {
  /** "Promote checkout-api-3bc86 to te", "Export to pr". */
  label: string;
  /** Why the button is off, or what the edge means ("in sync"). */
  note?: string;
  /** Present when the promotion can be proposed now. */
  onClick?: () => void;
  /** The target runs the source's release already. */
  inSync?: boolean;
};

type EnvNode = Node<{ content: ReactNode }, 'environment'>;
type PromoEdge = Edge<PromotionAction & { export: boolean }, 'promotion'>;

const NODE_WIDTH = 320;
/**
 * Arrows leave and enter the cards at their headers, a fixed distance from the top, not at the
 * middle: cards differ in height, so middles would put a sequence's arrows on a slant.
 */
const HANDLE_Y = 34;
/** Where a branch turns: this far right of the source, so every branch runs straight into its target. */
const BRANCH_AT = 40;

const EnvironmentNode = ({ data }: NodeProps<EnvNode>) => (
  <div style={{ width: NODE_WIDTH }}>
    <Handle type="target" position={Position.Left} isConnectable={false} style={{ opacity: 0, top: HANDLE_Y }} />
    {data.content}
    <Handle type="source" position={Position.Right} isConnectable={false} style={{ opacity: 0, top: HANDLE_Y }} />
  </div>
);

const PromotionEdge = ({ id, sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, markerEnd, style, data }: EdgeProps<PromoEdge>) => {
  const theme = useTheme();
  // A sequence is one straight line. A branch turns once, near the source, at a right angle (rounded
  // a little), and runs straight into its target; its button sits on that last straight part.
  const straight = Math.abs(sourceY - targetY) < 1;
  const centerX = straight ? (sourceX + targetX) / 2 : sourceX + BRANCH_AT;
  const [path] = getSmoothStepPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, centerX, borderRadius: 10 });
  const labelX = straight ? centerX : (centerX + targetX) / 2;
  const labelY = targetY;
  return (
    <>
      <BaseEdge id={id} path={path} markerEnd={markerEnd} style={style} />
      <EdgeLabelRenderer>
        <div
          className="nodrag nopan"
          style={{
            position: 'absolute',
            transform: `translate(-50%, -50%) translate(${labelX}px, ${labelY}px)`,
            pointerEvents: 'all',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            maxWidth: 190,
            textAlign: 'center',
          }}
        >
          {data?.inSync ? (
            <Chip size="small" variant="outlined" icon={<CheckIcon />} label="in sync" style={{ background: theme.palette.background.paper }} />
          ) : (
            <Button size="small" variant="contained" color={data?.export ? 'secondary' : 'primary'} disabled={!data?.onClick} onClick={data?.onClick}>
              {data?.label}
            </Button>
          )}
          {data?.note && (
            <Typography variant="caption" color="textSecondary"
              style={{ lineHeight: 1.2, marginTop: 4, padding: '1px 4px', borderRadius: 3, background: theme.palette.background.default }}>
              {data.note}
            </Typography>
          )}
        </div>
      </EdgeLabelRenderer>
    </>
  );
};

const nodeTypes = { environment: EnvironmentNode };
const edgeTypes = { promotion: PromotionEdge };

/**
 * The promotion pipeline as a graph: one node per environment (the card the caller renders), one
 * edge per promotion path with the action it proposes.
 */
export const PromotionFlow = ({ pipeline, card, action, height = 440 }: {
  pipeline: Pipeline;
  card: (env: string) => ReactNode;
  action: (source: string, target: string, exportToProduction: boolean) => PromotionAction;
  /** CSS height; the Deploy tab passes one that fills the window. */
  height?: number | string;
}) => {
  const theme = useTheme();
  const { nodes, edges } = useMemo(() => {
    const envs = environmentOrder(pipeline);
    const links = promotionEdges(pipeline);
    const pos = grid(envs, ranks(envs, links.map(l => [l.source, l.target])), NODE_WIDTH + 240, 340);
    const n: EnvNode[] = envs.map(env => ({
      id: env,
      type: 'environment',
      position: pos.get(env)!,
      data: { content: card(env) },
      draggable: false,
      selectable: false,
    }));
    const e: PromoEdge[] = links.map(l => {
      const a = action(l.source, l.target, l.export);
      const colour = a.inSync ? theme.palette.success.main : a.onClick ? (l.export ? theme.palette.secondary.main : theme.palette.primary.main) : theme.palette.text.disabled;
      return {
        id: `${l.source}->${l.target}`,
        source: l.source,
        target: l.target,
        type: 'promotion',
        animated: !!a.onClick,
        markerEnd: { type: MarkerType.ArrowClosed, color: colour },
        style: { stroke: colour, strokeWidth: 2, strokeDasharray: l.export ? '6 4' : undefined },
        data: { ...a, export: l.export },
      };
    });
    return { nodes: n, edges: e };
  }, [pipeline, card, action, theme]);

  return (
    <div style={{ height, minHeight: 400, border: `1px solid ${theme.palette.divider}`, borderRadius: 4 }}>
      <ReactFlowProvider>
        <ReactFlow
          nodes={nodes}
          edges={edges}
          nodeTypes={nodeTypes}
          edgeTypes={edgeTypes}
          colorMode={theme.palette.type === 'dark' ? 'dark' : 'light'}
          fitView
          fitViewOptions={{ padding: 0.08 }}
          minZoom={0.3}
          maxZoom={1.2}
          zoomOnScroll={false}
          preventScrolling={false}
          nodesConnectable={false}
        >
          <Controls showInteractive={false} />
        </ReactFlow>
      </ReactFlowProvider>
    </div>
  );
};
