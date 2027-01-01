#!/usr/bin/env node

/**
 * Android Device MCP Server
 * MCP server for Android device interaction via ADB — UI hierarchy capture,
 * element finding with obstruction detection, tap, and navigation.
 */

import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import {
  CallToolRequestSchema,
  ListToolsRequestSchema,
} from '@modelcontextprotocol/sdk/types.js';
import type { ToolDefinition } from './utils/validation.js';
import capture from './tools/capture.js';
import findElement from './tools/find-element.js';
import tapAt from './tools/tap-at.js';
import tapElement from './tools/tap-element.js';
import navigate from './tools/navigate.js';
import inputText from './tools/input-text.js';

/**
 * Largest combined number of array elements and object members a single
 * tools/call arguments payload may contain. Mirrors the SDK's
 * maxToolInputElements mitigation (GHSA-46jr-4wx8-v453), which is only
 * exposed on the high-level McpServer, not the low-level Server used here.
 * This tool is stdio-only with small, flat arguments, so the cap is generous.
 */
const MAX_TOOL_INPUT_ELEMENTS = 10_000;

function countInputElements(value: unknown, budget: { remaining: number }): boolean {
  if (Array.isArray(value)) {
    budget.remaining -= value.length;
    return budget.remaining >= 0 && value.every((item) => countInputElements(item, budget));
  }
  if (value !== null && typeof value === 'object') {
    const entries = Object.values(value);
    budget.remaining -= entries.length;
    return budget.remaining >= 0 && entries.every((item) => countInputElements(item, budget));
  }
  return true;
}

const tools: ToolDefinition[] = [capture, findElement, tapAt, tapElement, navigate, inputText];

async function main() {
  const server = new Server(
    { name: 'android-device-mcp', version: '1.0.0' },
    { capabilities: { tools: {} } },
  );

  server.setRequestHandler(ListToolsRequestSchema, async () => ({
    tools: tools.map(t => ({
      name: t.name,
      description: t.description,
      inputSchema: t.inputSchema,
    })),
  }));

  server.setRequestHandler(CallToolRequestSchema, async (request) => {
    const { name, arguments: args } = request.params;

    if (!countInputElements(args ?? {}, { remaining: MAX_TOOL_INPUT_ELEMENTS })) {
      throw new Error(`Tool arguments exceed ${MAX_TOOL_INPUT_ELEMENTS} elements`);
    }
    const tool = tools.find(t => t.name === name);

    if (!tool) {
      throw new Error(`Unknown tool: ${name}`);
    }

    try {
      const result = await tool.handler(args || {});
      return { content: [{ type: 'text', text: result }] };
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      console.error(`Tool error (${name}):`, message);
      return { content: [{ type: 'text', text: `Error: ${message}` }], isError: true };
    }
  });

  const transport = new StdioServerTransport();
  await server.connect(transport);
}

main().catch((error) => {
  console.error('Fatal error:', error);
  process.exit(1);
});
