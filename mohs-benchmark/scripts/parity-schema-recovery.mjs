import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { once } from "node:events";
import { randomUUID, createHash } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

const [dialect, revision, directory, h2Jar, candidateJar] = process.argv.slice(2);
assert.ok(["h2","postgresql","mysql","sqlserver"].includes(dialect));
assert.match(revision,/^[a-f0-9]{40}$/);
const dir=path.resolve(directory);
await mkdir(dir);
const password="Mh1!"+randomUUID().replaceAll("-","");
const env={...process.env,PGPASSWORD:password,POSTGRES_PASSWORD:password,MYSQL_PWD:password,MYSQL_ROOT_PASSWORD:password,SQLCMDPASSWORD:password,MSSQL_SA_PASSWORD:password};
const cli=(program,args,input)=>execFileSync(program,args,{env,input,encoding:"utf8",windowsHide:true,timeout:90000,stdio:["pipe","pipe","pipe"],maxBuffer:32*1024*1024}).trim();
const docker=(args,input)=>cli("docker",args,input);
let container, port, scriptNumber=0;
async function sql(db,statement) {
  if(dialect==="h2"){
    const sqlFile=path.join(dir,"query-"+(++scriptNumber)+".sql");
    await writeFile(sqlFile,statement);
    // RunScript with showResults preserves result rows and reports SQL errors through the process exit.
    return cli("java",["-cp",h2Jar,"org.h2.tools.RunScript","-url","jdbc:h2:file:"+path.join(dir,db),"-user","sa","-script",sqlFile,"-showResults"]);
  }
  if(dialect==="postgresql")return docker(["exec","-i",container,"psql","-X","-qAt","-v","ON_ERROR_STOP=1","-U","postgres","-d",db],statement);
  if(dialect==="mysql")return docker(["exec","-i","-e","MYSQL_PWD",container,"mysql","-uroot","-N","-B",db],statement);
  return docker(["exec","-i","-e","SQLCMDPASSWORD",container,"/opt/mssql-tools18/bin/sqlcmd","-I","-C","-b","-W","-h","-1","-S","localhost","-U","sa","-d",db],"SET NOCOUNT ON;\n"+statement);
}
async function prepare() {
  if(dialect==="h2")return;
  const settings={postgresql:["-e","POSTGRES_PASSWORD","postgres:16-alpine"],mysql:["-e","MYSQL_ROOT_PASSWORD","mysql:8.0"],sqlserver:["-e","ACCEPT_EULA=Y","-e","MSSQL_SA_PASSWORD","mcr.microsoft.com/mssql/server:2025-latest"]};
  const dbPort={postgresql:5432,mysql:3306,sqlserver:1433}[dialect];
  container=docker(["run","--rm","-d",...(candidateJar?["-p","127.0.0.1::"+dbPort]:[]),...settings[dialect]]);
  if(candidateJar)port=docker(["port",container,String(dbPort)]).split(":").at(-1);
  const admin={postgresql:"postgres",mysql:"mysql",sqlserver:"master"}[dialect];
  for(let i=0;i<90;i++){
    try{await sql(admin,"SELECT 1;");break;}catch(error){if(i===89)throw error;await sleep(1000);}
  }
  await sql(admin,"CREATE DATABASE legacy;");
  if(dialect==="sqlserver")await sql(admin,"ALTER DATABASE legacy SET READ_COMMITTED_SNAPSHOT ON;");
  else await sql(admin,"CREATE DATABASE recovered;");
}
const timestamp="'2026-10-01 12:34:56'";
const id=n=>"'00000000-0000-7000-8000-"+n.toString().padStart(12,"0")+"'";
async function seed(){
  const bool=value=>dialect==="sqlserver"?Number(value):String(value).toUpperCase();
  const statements=[
    "INSERT INTO mohs_job_definitions (job_key,name,schedule_type,interval_micros,interval_after_finish,misfire,source,paused,created_at,updated_at,executable_key,input_contract) VALUES ('every-job','Daily','INTERVAL',60000000,"+bool(false)+",'FIRE_NOW','PROGRAMMATIC',"+bool(true)+","+timestamp+","+timestamp+",'every-job','every-job');",
    "INSERT INTO mohs_job_definitions (job_key,name,schedule_type,misfire,source,created_at,updated_at,executable_key,input_contract) VALUES ('every-job2','Manual','ON_DEMAND','FIRE_NOW','PROGRAMMATIC',"+timestamp+","+timestamp+",'every-job2','every-job2');",
    "INSERT INTO mohs_batches(id,name,total,succeeded,failed,created_at) VALUES ("+id(30)+",'batch',2,1,1,"+timestamp+");",
    "INSERT INTO mohs_nodes(node_id,state,last_heartbeat_at,expires_at) VALUES ("+id(20)+",'STOPPED',"+timestamp+","+timestamp+");",
    "INSERT INTO mohs_rate_limits(name,max_count,window_micros,tokens,refilled_at) VALUES ('shared',20,60000000,12,"+timestamp+");",
  ];
  for(let i=0;i<6;i++){
    const state=["PENDING","PENDING","PENDING","SUCCEEDED","FAILED","CANCELLED"][i];
    statements.push("INSERT INTO mohs_execution(execution_id,job_key,state,created_at,scheduled_at,finished_at,actor,batch_id,payload,input_contract,idempotency_key) VALUES ("+id(i)+",'every-job2','"+state+"',"+timestamp+","+timestamp+","+(i>=3?timestamp:"NULL")+",'probe',"+(i===3||i===4?id(30):"NULL")+",'{}','every-job2','recover-"+i+"');");
  }
  statements.push("INSERT INTO mohs_work(job_key,attempt,execution_id,work_state,visible_at) VALUES ('every-job2',1,"+id(0)+",'READY',"+timestamp+");",
    "INSERT INTO mohs_work(job_key,attempt,execution_id,work_state,node_id,claim_token,claimed_at) VALUES ('every-job2',1,"+id(1)+",'LEASED',"+id(20)+","+id(21)+","+timestamp+");",
    "INSERT INTO mohs_work(job_key,attempt,execution_id,work_state,visible_at) VALUES ('every-job2',2,"+id(2)+",'READY',"+timestamp+");",
    "INSERT INTO mohs_idempotency(job_key,idempotency_key,execution_id,created_at,scheduled_at,actor) VALUES ('every-job2','recover-0',"+id(0)+","+timestamp+","+timestamp+",'probe');");
  await sql("legacy",statements.join("\n"));
}
const projections=[
  ["mohs_catalog","singleton,fingerprint","singleton"],
  ["mohs_job_definitions","job_key,name,schedule_type,paused,interval_micros,created_at,input_contract","job_key"],
  ["mohs_execution","execution_id,job_key,state,scheduled_at,finished_at,payload,idempotency_key,batch_id","execution_id"],
  ["mohs_idempotency","job_key,idempotency_key,execution_id,created_at,scheduled_at,actor","job_key,idempotency_key"],
  ["mohs_work","execution_id,work_state,visible_at,node_id,claim_token,claimed_at","execution_id"],
  ["mohs_nodes","node_id,state,last_heartbeat_at","node_id"],
  ["mohs_batches","id,total,succeeded,failed,created_at","id"],
  ["mohs_rate_limits","name,max_count,window_micros,tokens,refilled_at","name"],
];
const hash=s=>createHash("sha256").update(s).digest("hex");
async function digest(db) {
  const data=await sql(db,projections.map(([table,columns,order])=>"SELECT "+columns+" FROM "+table+" ORDER BY "+order+";").join("\n"));
  return hash(data);
}
async function resumeWorkers() {
  const urls = {
    h2: "jdbc:h2:file:" + path.join(dir, "recovered"),
    postgresql: "jdbc:postgresql://127.0.0.1:" + port + "/recovered",
    mysql: "jdbc:mysql://127.0.0.1:" + port + "/recovered?allowPublicKeyRetrieval=true&useSSL=false",
    sqlserver: "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=recovered;encrypt=false",
  };
  const users = { h2:"sa", postgresql:"postgres", mysql:"root", sqlserver:"sa" };
  const worker = spawn("java", ["-Xms96m", "-Xmx384m", "-jar", path.resolve(candidateJar),
    "--server.address=127.0.0.1", "--server.port=0", "--mohs.api.enabled=true", "--mohs.jdbc.dialect=" + dialect,
    "--spring.sql.init.mode=never"], {
      windowsHide: true, stdio: ["ignore","pipe","pipe"],
      env: {...process.env, SPRING_DATASOURCE_URL:urls[dialect], SPRING_DATASOURCE_USERNAME:users[dialect],
        SPRING_DATASOURCE_PASSWORD:dialect === "h2" ? "" : password},
  });
  const exit = once(worker, "close");
  let log = "";
  for (const stream of [worker.stdout,worker.stderr]) stream.on("data", chunk => { log += chunk; });
  try {
    for(let i=0;i<300 && !log.includes("Tomcat started on port") && worker.exitCode===null;i++)await sleep(100);
    const httpPort = log.match(/Tomcat started on port (\d+)/)?.[1];
    assert.ok(httpPort, "Restored host failed to start. See worker.log.");
    const api = "http://127.0.0.1:"+httpPort+"/api/mohs/v1";
    const response = await fetch(api+"/jobs/every-job2/schedule", { method:"POST", headers:{"Content-Type":"application/json"}, body:'{"payload":{}}' });
    assert.equal(response.status,202);
    const {executionId} = await response.json();
    for(let i=0;i<100;i++){
      const record=await (await fetch(api+"/executions/"+executionId)).json();
      const restoredId=id(0).slice(1,-1);
      const pending=await (await fetch(api+"/executions/"+restoredId)).json();
      if(record.state==="SUCCEEDED" && pending.state==="SUCCEEDED"){
        assert.ok(record.context.startedNodeId);
        assert.equal(record.context.startedNodeId,pending.context.startedNodeId);
        return {executionId, state:record.state, nodeId:record.context.startedNodeId, restoredReadyId:restoredId, restoredReadyState:pending.state};
      }
      await sleep(100);
    }
    throw Error("Post-restore job did not complete");
  } finally {
    if(worker.exitCode===null)worker.kill();
    await exit;
    await writeFile(path.join(dir,"worker.log"),log);
  }
}
const root="mohs-store-jdbc/src/main/resources/";
const changes=["job-metadata","attempt-start","execution-context","activity-history"];
async function applyChanges(db, selected){
  for(const change of selected)await sql(db,await readFile(root+"schema-changes/"+change+"/"+dialect+".sql","utf8"));
}
const stages=[];
async function stage(name,fn){const start=performance.now();const result=await fn();stages.push({name,ms:performance.now()-start});return result;}
try {
  await prepare();
  await sql("legacy",cli("git",["show",revision+":"+root+"schema-"+dialect+".sql"]));
  await seed();
  const expected=await digest("legacy");
  let backup;
  const logical=path.join(dir,"backup.sql").replaceAll("\\","/").replaceAll("'","''");
  await stage("backup",async()=>{
    if(dialect==="h2") await sql("legacy","SCRIPT TO '"+logical+"';");
    else if(dialect==="sqlserver"){
      await sql("master","BACKUP DATABASE legacy TO DISK='/var/opt/mssql/data/parity.bak' WITH INIT,CHECKSUM; RESTORE VERIFYONLY FROM DISK='/var/opt/mssql/data/parity.bak' WITH CHECKSUM;");
      docker(["cp",container+":/var/opt/mssql/data/parity.bak",path.join(dir,"backup.bak")]);
    } else {
      backup=dialect==="postgresql"?docker(["exec",container,"pg_dump","-U","postgres","--no-owner","--no-privileges","legacy"])
        :docker(["exec","-e","MYSQL_PWD",container,"mysqldump","-uroot","--single-transaction","--no-tablespaces","--set-gtid-purged=OFF","legacy"]);
      await writeFile(logical,backup);
    }
  });
  await stage("upgrade",async()=>{
    await applyChanges("legacy",changes.slice(0,2));
    // The migration client exits between steps. Verify the original rows before resuming it.
    assert.equal(await digest("legacy"),expected);
    await applyChanges("legacy",changes.slice(2));
    await sql("legacy","SELECT description,owner,last_started_at FROM mohs_job_definitions; SELECT started_node_id,started_runner FROM mohs_execution; SELECT covered_since FROM mohs_history_coverage;");
    assert.equal(await digest("legacy"),expected);
  });
  // Deliberate divergence after backup, to show what a restore discards.
  await sql("legacy","UPDATE mohs_rate_limits SET tokens=11 WHERE name='shared';");
  assert.notEqual(await digest("legacy"),expected);
  await stage("restore",async()=>{
    if(dialect==="h2") await sql("recovered","RUNSCRIPT FROM '"+logical+"';");
    else if(dialect==="sqlserver") await sql("master","RESTORE DATABASE recovered FROM DISK='/var/opt/mssql/data/parity.bak' WITH MOVE 'legacy' TO '/var/opt/mssql/data/recovered.mdf', MOVE 'legacy_log' TO '/var/opt/mssql/data/recovered_log.ldf', CHECKSUM;");
    else await sql("recovered",await readFile(logical,"utf8"));
    assert.equal(await digest("recovered"),expected);
  });
  let resumed;
  if(candidateJar){
    await stage("reexpand",async()=>{
      await applyChanges("recovered",changes);
      assert.equal(await digest("recovered"),expected);
    });
    resumed=await stage("resumeWorkers",resumeWorkers);
  }
  await writeFile(path.join(dir,"result.json"),JSON.stringify({dialect,revision,interruptedAfter:changes[1],lateWriteLostOnRestore:true,resumed,projections:projections.map(([table])=>table),digest:expected,stages},null,2));
}finally{if(container)docker(["stop","-t","3",container]);}
