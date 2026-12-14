'use strict';
// Vercel serverless entry. vercel.json rewrites /api/(.*) to this function,
// so subpaths like /api/students/123/ledger reach the handler with the
// original URL intact. (An exact "/api" rewrite would 404 every subpath.)
const { createApp } = require('../src/app');
module.exports = createApp();
