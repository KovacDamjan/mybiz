export type Identity = {username:string;organizations:{id:string;legal_name:string;role:string}[]};
export async function csrf():Promise<{token:string;headerName:string}> {
 const r=await fetch('/api/v1/auth/csrf',{cache:'no-store'});
 if(!r.ok)throw Error('csrf');
 return r.json();
}
export async function identity():Promise<Identity|null> {
 const r=await fetch('/api/v1/auth/me',{cache:'no-store'});
 if(r.status===401)return null;
 if(!r.ok)throw Error('identity');
 return r.json();
}
export async function authenticate(username:string,password:string,secondFactor=""){
 const t=await csrf();
 const r=await fetch('/api/v1/auth/login',{method:'POST',headers:{[t.headerName]:t.token,'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams({username,password,secondFactor})});
 if(r.status===428)throw Error('second-factor-required');
 if(r.status===429)throw Error('login-limited');
 if(!r.ok)throw Error('login');
 const user=await identity();if(!user)throw Error('identity');return user;
}
export async function logout(){
 const t=await csrf();const r=await fetch('/api/v1/auth/logout',{method:'POST',headers:{[t.headerName]:t.token}});
 if(!r.ok)throw Error('logout');
}
