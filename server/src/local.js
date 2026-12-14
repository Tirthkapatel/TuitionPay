'use strict';
// Local development server: npm start
const http = require('http');
const { createApp } = require('./app');
const port = Number(process.env.PORT || 4000);
const server = http.createServer(createApp());
server.listen(port, () => {
  console.log(`Your Tuition Classes server (Jay Swaminarayan)`);
  console.log(`Listening on http://localhost:${port}  —  try http://localhost:${port}/api/health`);
  console.log(process.env.TURSO_DATABASE_URL ? 'Storage: Turso/libSQL' : 'Storage: local file data/db.json');
});
