// Vercel serverless entry point.
// All /api/* requests are rewritten here (see vercel.json) and handled
// by the same Express app used locally.
export { default } from '../src/server.js';
