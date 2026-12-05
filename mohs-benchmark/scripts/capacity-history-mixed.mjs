import assert from "node:assert/strict";
import { spawn, execFileSync } from "node:child_process";
import { randomUUID, createHash } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { once } from "node:events";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { setTimeout as sleep } from "node:timers/promises";

// Each invocation owns its container and creates a fresh database for each process.
const [dialect, control, candidate, directory] = process.argv.slice(2);
const ports = { h2: 0, postgresql: 5432, mysql: 3306, sqlserver: 1433 };
assert.ok(Object.hasOwn(ports, dialect) && control && candidate && directory);
const output = path.resolve(directory);
await mkdir(output);
const secret = "Mh1!" + randomUUID().replaceAll("-", "");
const images = { postgresql: "postgres:16-alpine", mysql: "mysql:8.0", sqlserver: "mcr.microsoft.com/mssql/server:2025-latest" };
const env = { ...process.env, POSTGRES_PASSWORD: secret, MYSQL_ROOT_PASSWORD: secret, MSSQL_SA_PASSWORD: secret, SQLCMDPASSWORD: secret, MYSQL_PWD: secret };
function docker(...args) {
  return execFileSync("docker", args, { env, encoding: "utf8", windowsHide: true, timeout: 45000, stdio: ["ignore", "pipe", "pipe"] }).trim();
}
let container;
let port;
function sql(statement) {
  if (dialect === "postgresql") return docker("exec", container, "psql", "-U", "postgres", "-v", "ON_ERROR_STOP=1", "-c", statement);
  if (dialect === "mysql") return docker("exec", "-e", "MYSQL_PWD", container, "mysql", "-uroot", "-e", statement);
  return docker("exec", "-e", "SQLCMDPASSWORD", container, "/opt/mssql-tools18/bin/sqlcmd", "-S", "localhost", "-U", "sa", "-C", "-b", "-Q", statement);
}
async function prepare() {
  if (dialect === "h2") return;
  const imageEnv = { postgresql: ["-e", "POSTGRES_PASSWORD"], mysql: ["-e", "MYSQL_ROOT_PASSWORD"], sqlserver: ["-e", "MSSQL_SA_PASSWORD", "-e", "ACCEPT_EULA=Y"] };
  container = docker("run", "--rm", "-d", "-p", "127.0.0.1::" + ports[dialect], ...imageEnv[dialect], images[dialect]);
  port = docker("port", container, String(ports[dialect])).split(":").at(-1);
  for (let attempt = 0; attempt < 90; attempt++) {
    try { sql("SELECT 1"); return; } catch (error) { if (attempt === 89) throw error; await sleep(1000); }
  }
}
function percentile(series, fraction) {
  return series.toSorted((a,b) => a-b)[Math.ceil(series.length * fraction) - 1];
}
async function run(label, jar, sequence) {
  const db = "mixed" + sequence;
  if (dialect !== "h2") sql("CREATE DATABASE " + db);
  if (dialect === "sqlserver") sql("ALTER DATABASE " + db + " SET READ_COMMITTED_SNAPSHOT ON");
  const url = { h2: "jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", mysql: "jdbc:mysql://127.0.0.1:" + port + "/" + db + "?allowPublicKeyRetrieval=true&useSSL=false",
    postgresql: "jdbc:postgresql://127.0.0.1:" + port + "/" + db, sqlserver: "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + db + ";encrypt=false" }[dialect];
  const username = { h2:"sa", mysql:"root", postgresql:"postgres", sqlserver:"sa" }[dialect];
  const seed = path.join(output, label + "-seed.sql");
  const dates = [Date.now() - 86400000 * 3, Date.now() - 1800000].map(ms => new Date(ms).toISOString().slice(0, 19).replace("T"," "));
  const stmts = [];
  for (let i = 0; i < 2048; i += 128) {
    const rows = Array.from({length:128}, (_, off) => {
      const n = i + off, d = dates[n < 512 ? 0 : 1];
      return "('00000000-0000-7000-8000-" + n.toString(16).padStart(12,"0") + "','seed','SUCCEEDED','" + d + "','" + d + "','" + d + "','probe','{}','probe')";
    });
    stmts.push("INSERT INTO mohs_execution(execution_id,job_key,state,scheduled_at,created_at,finished_at,actor,payload,input_contract) VALUES " + rows.join(",") + ";");
  }
  await writeFile(seed, stmts.join("\n"));
  const recording = path.join(output, label + ".jfr");
  const proc = spawn("java", ["-Xms256m", "-Xmx512m", "-XX:ActiveProcessorCount=4", "-Duser.timezone=UTC",
    "-XX:StartFlightRecording=settings=profile,dumponexit=true,filename=" + recording, "-jar", path.resolve(jar),
    "--server.port=0", "--server.address=127.0.0.1", "--mohs.api.enabled=true", "--mohs.jdbc.dialect=" + dialect,
    "--mohs.engine.history-retention=1d", "--mohs.lifecycle.startup-delay=2s", "--spring.sql.init.mode=always",
    "--spring.sql.init.schema-locations=classpath:schema-" + dialect + ".sql", "--spring.sql.init.data-locations=" + pathToFileURL(seed).href],
    { windowsHide:true, env:{...process.env, SPRING_DATASOURCE_URL:url, SPRING_DATASOURCE_USERNAME:username, SPRING_DATASOURCE_PASSWORD:dialect === "h2" ? "" : secret}, stdio:["ignore","pipe","pipe"] });
  const closed = once(proc, "close");
  let log = "", httpPort;
  for (const stream of [proc.stdout,proc.stderr]) stream.on("data", bytes => { log += bytes; httpPort ??= log.match(/Tomcat started on port (\d+)/)?.[1]; });
  const measurements = [];
  try {
    for (let n=0; n<600 && !httpPort && proc.exitCode === null; n++) await sleep(100);
    assert.ok(httpPort, "Application startup failed, see server log");
    const base = "http://127.0.0.1:" + httpPort + "/api/mohs/v1";
    async function call(route, method = "GET") {
      const response = await fetch(base + route, {method, ...(method === "POST" ? {headers:{"Content-Type":"application/json"},body:'{"payload":{}}'} : {})});
      assert.ok(response.ok, route + " HTTP " + response.status); return response.json();
    }
    const identities = new Set();
    for (let block = 0; block <= 3; block++) {
      const submitted = [], reads = [], slots = [], attention = [], recent = [], ids = [];
      async function timed(t, f) { const start = performance.now(); const value = await f(); t.push(performance.now()-start); return value; }
      const start = performance.now();
      await Promise.all([
        ...Array.from({length:2}, async () => { for(let i=0;i<32;i++) ids.push((await timed(submitted,()=>call("/jobs/every-job2/schedule","POST"))).executionId); }),
        ...Array.from({length:2}, async () => { for(let i=0;i<32;i++) {
          const data = await timed(reads,()=>call("/overview/activity?window=" + [1,6,24][i%3] + "h"));
          assert.equal(data.succeeded, data.buckets.reduce((sum,b)=>sum+b.succeeded,0));
        }}),
        (async () => { for(let i=0;i<16;i++) {
          const rows = await timed(attention,()=>call(label === "control" ? "/executions?status=FAILED&size=5" : "/executions/browse?status=FAILED&size=5"));
          assert.ok(rows.items.length<=5);
          if(label==="candidate") assert.equal((await timed(recent,()=>call("/executions/browse?size=5"))).items.length,5);
        }})(),
        (async () => { for(let i=0;i<32;i++) {
          const r = await timed(slots,()=>call(label === "control" ? "/runners" : "/runners/capacity"));
          if(label === "candidate") { assert.ok(r.nodeId); identities.add(r.nodeId); assert.ok(r.runners.every(v=>v.queued>=0 && v.active>=0 && v.active<=v.max)); }
        }})(),
      ]);
      for(let i=0;i<600;i++) {
        const snapshot = await call("/executions/browse?jobKey=every-job2&size=1");
        if(snapshot.countsByStatus.SUCCEEDED === (block+1)*64) break;
        if(i===599) throw Error("Scheduler did not drain the measured workload");
        await sleep(50);
      }
      assert.equal(new Set(ids).size,64);
      const latency = times => ({p50:percentile(times,.5),p95:percentile(times,.95),p99:percentile(times,.99)});
      measurements.push({block,elapsedMs:performance.now()-start,submission:latency(submitted),history:latency(reads),runner:latency(slots),attention:latency(attention),recent:recent.length ? latency(recent) : null});
    }
    const retained = await call("/executions/browse?jobKey=seed&size=1");
    assert.equal(retained.total,1536,"Expired fixtures must be pruned");
    if(label==="candidate") assert.equal(identities.size,1);
    for(const [cmd, file] of [["VM.flags","flags"],["GC.heap_info","heap"],["JFR.dump","recording"]]) {
      const extra = cmd==="JFR.dump" ? ["filename="+recording] : [];
      const result = execFileSync("jcmd",[String(proc.pid),cmd,...extra],{encoding:"utf8",windowsHide:true});
      await writeFile(path.join(output,label+"-"+file+".txt"),result);
    }
    await writeFile(path.join(output,label+".json"),JSON.stringify({dialect,label,sha256:createHash("sha256").update(await readFile(jar)).digest("hex"),retained:retained.total,measurements},null,2));
  } finally { if(proc.exitCode===null) proc.kill(); await closed; await writeFile(path.join(output,label+".log"),log); }
}
try {
  await prepare();
  const variants = dialect === "mysql" || dialect === "h2" ? [["control",control],["candidate",candidate]] : [["candidate",candidate],["control",control]];
  for(const [index,[label,jar]] of variants.entries()) await run(label,jar,index);
} finally { if(container) docker("stop","-t","3",container); }
